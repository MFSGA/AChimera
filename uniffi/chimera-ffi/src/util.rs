use std::{path::Path, time::Duration};

use reqwest::redirect::Policy;
use tokio_stream::StreamExt;

use crate::ChimeraError;

#[derive(uniffi::Record)]
pub struct DownloadResult {
    pub success: bool,
    pub file_size: u64,
    pub error_message: Option<String>,
    pub subscription_info: Option<SubscriptionInfo>,
}

#[derive(uniffi::Record, Default, Clone)]
pub struct SubscriptionInfo {
    pub upload: Option<u64>,
    pub download: Option<u64>,
    pub total: Option<u64>,
    pub expire: Option<u64>,
}

#[derive(uniffi::Record, Clone)]
pub struct DownloadProgress {
    pub downloaded: u64,
    pub total: u64,
}

#[uniffi::export(callback_interface)]
pub trait DownloadProgressCallback: Send + Sync {
    fn on_progress(&self, progress: DownloadProgress);
}

#[derive(Clone, Copy)]
pub(crate) struct DownloadLimits {
    pub connect_timeout: Duration,
    pub total_timeout: Duration,
    pub max_redirects: usize,
    pub max_bytes: u64,
}

impl Default for DownloadLimits {
    fn default() -> Self {
        Self {
            connect_timeout: Duration::from_secs(DEFAULT_CONNECT_TIMEOUT_SECS),
            total_timeout: Duration::from_secs(DEFAULT_TOTAL_TIMEOUT_SECS),
            max_redirects: DEFAULT_MAX_REDIRECTS,
            max_bytes: DEFAULT_MAX_DOWNLOAD_BYTES,
        }
    }
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn download_file(
    url: String,
    output_path: String,
    user_agent: Option<String>,
    proxy_url: Option<String>,
) -> Result<DownloadResult, ChimeraError> {
    download_file_with_progress(url, output_path, user_agent, proxy_url, None).await
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn download_file_with_progress(
    url: String,
    output_path: String,
    user_agent: Option<String>,
    proxy_url: Option<String>,
    progress_callback: Option<Box<dyn DownloadProgressCallback>>,
) -> Result<DownloadResult, ChimeraError> {
    download_file_with_progress_and_limits(
        url,
        output_path,
        user_agent,
        proxy_url,
        progress_callback,
        DownloadLimits::default(),
    )
    .await
}

pub(crate) async fn download_file_with_progress_and_limits(
    url: String,
    output_path: String,
    user_agent: Option<String>,
    proxy_url: Option<String>,
    progress_callback: Option<Box<dyn DownloadProgressCallback>>,
    limits: DownloadLimits,
) -> Result<DownloadResult, ChimeraError> {
    let user_agent = user_agent.unwrap_or_else(|| "chimera-android/0.1.0".to_string());
    let mut client_builder = reqwest::Client::builder()
        .user_agent(user_agent)
        // Redirects may cross origins. Never send the previous subscription URL as Referer.
        .referer(false)
        .connect_timeout(limits.connect_timeout)
        .timeout(limits.total_timeout)
        .redirect(Policy::limited(limits.max_redirects));

    if let Some(proxy_url) = proxy_url.filter(|it| !it.trim().is_empty()) {
        let proxy = reqwest::Proxy::all(&proxy_url)
            .map_err(|error| request_error("invalid proxy url", error.without_url()))?;
        client_builder = client_builder.proxy(proxy);
    }

    let client = client_builder
        .build()
        .map_err(|error| request_error("failed to build http client", error.without_url()))?;

    let response = client
        .get(&url)
        .send()
        .await
        .map_err(|error| download_request_error(error, limits))?;

    let status = response.status();
    if !status.is_success() {
        return Ok(DownloadResult {
            success: false,
            file_size: 0,
            error_message: Some(format!(
                "HTTP {} - {}",
                status.as_u16(),
                status.canonical_reason().unwrap_or("Unknown")
            )),
            subscription_info: None,
        });
    }

    let subscription_info = response
        .headers()
        .get("subscription-userinfo")
        .and_then(|value| value.to_str().ok())
        .and_then(parse_subscription_userinfo);

    let total_size = response.content_length().unwrap_or(0);
    if total_size > limits.max_bytes {
        return Err(download_size_error(limits.max_bytes));
    }
    if let Some(callback) = progress_callback.as_ref() {
        callback.on_progress(DownloadProgress {
            downloaded: 0,
            total: total_size,
        });
    }

    let mut stream = response.bytes_stream();
    let mut downloaded = 0_u64;
    let mut buffer = Vec::with_capacity(total_size as usize);

    while let Some(chunk) = stream.next().await {
        let chunk = chunk
            .map_err(|error| request_error("failed to read response chunk", error.without_url()))?;
        let next_downloaded = downloaded.saturating_add(chunk.len() as u64);
        if next_downloaded > limits.max_bytes {
            return Err(download_size_error(limits.max_bytes));
        }
        downloaded = next_downloaded;
        buffer.extend_from_slice(&chunk);

        if let Some(callback) = progress_callback.as_ref() {
            callback.on_progress(DownloadProgress {
                downloaded,
                total: total_size,
            });
        }
    }

    if let Some(parent) = Path::new(&output_path).parent() {
        tokio::fs::create_dir_all(parent)
            .await
            .map_err(|error| request_error("failed to create output dir", error))?;
    }

    tokio::fs::write(&output_path, &buffer)
        .await
        .map_err(|error| request_error("failed to write downloaded file", error))?;

    Ok(DownloadResult {
        success: true,
        file_size: buffer.len() as u64,
        error_message: None,
        subscription_info,
    })
}

fn parse_subscription_userinfo(value: &str) -> Option<SubscriptionInfo> {
    let mut info = SubscriptionInfo::default();
    for part in value.split(';') {
        let Some((key, value)) = part.trim().split_once('=') else {
            continue;
        };
        let Ok(value) = value.trim().parse::<u64>() else {
            continue;
        };
        match key.trim().to_ascii_lowercase().as_str() {
            "upload" => info.upload = Some(value),
            "download" => info.download = Some(value),
            "total" => info.total = Some(value),
            "expire" => info.expire = Some(value),
            _ => {}
        }
    }
    (info.upload.is_some()
        || info.download.is_some()
        || info.total.is_some()
        || info.expire.is_some())
    .then_some(info)
}

fn download_request_error(error: reqwest::Error, limits: DownloadLimits) -> ChimeraError {
    let details = if error.is_timeout() && error.is_connect() {
        format!(
            "download connection timed out after {} seconds",
            limits.connect_timeout.as_secs_f64()
        )
    } else if error.is_timeout() {
        format!(
            "download request timed out after {} seconds",
            limits.total_timeout.as_secs_f64()
        )
    } else if error.is_redirect() {
        format!(
            "download redirect limit exceeded (maximum {})",
            limits.max_redirects
        )
    } else {
        // Both the original URL and redirect targets may contain subscription credentials.
        format!("failed to send request: {}", error.without_url())
    };
    ChimeraError::Runtime { details }
}

fn download_size_error(max_bytes: u64) -> ChimeraError {
    ChimeraError::Runtime {
        details: format!("download exceeds maximum size of {max_bytes} bytes"),
    }
}

fn request_error(prefix: &str, error: impl std::fmt::Display) -> ChimeraError {
    ChimeraError::Runtime {
        details: format!("{prefix}: {error}"),
    }
}

const DEFAULT_CONNECT_TIMEOUT_SECS: u64 = 10;
const DEFAULT_TOTAL_TIMEOUT_SECS: u64 = 60;
const DEFAULT_MAX_REDIRECTS: usize = 5;
// Keep aligned with ProfileImportPolicy.MAX_PROFILE_BYTES on Android.
const DEFAULT_MAX_DOWNLOAD_BYTES: u64 = 5 * 1024 * 1024;
