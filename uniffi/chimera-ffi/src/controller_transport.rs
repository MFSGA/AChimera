use crate::ChimeraError;
use crate::controller::ClashController;
use std::time::Duration;

#[cfg(unix)]
use http_body_util::{BodyExt, Full};
#[cfg(unix)]
use hyper::Request;
#[cfg(unix)]
use hyper::body::Bytes;
#[cfg(unix)]
use hyper_util::client::legacy::Client;
#[cfg(unix)]
use hyper_util::rt::TokioExecutor;
#[cfg(unix)]
use hyperlocal::{UnixConnector, Uri as UnixUri};

#[cfg(unix)]
pub(crate) type UnixClient = Client<UnixConnector, Full<Bytes>>;

fn request_budget(method: &str, path: &str) -> Duration {
    let route = path.split('?').next().unwrap_or(path);
    Duration::from_secs(match (method, route) {
        ("GET", "/memory" | "/connections/summary") => 3,
        ("PUT", "/configs") => 15,
        ("PUT", p) if p.starts_with("/providers/") => 30,
        ("GET", p) if p.starts_with("/providers/") && p.ends_with("/healthcheck") => 30,
        (_, "/network/reset" | "/dns/query") => 10,
        _ => 5,
    })
}

impl ClashController {
    pub(crate) fn for_socket_path(socket_path: String) -> Self {
        Self {
            socket_path,
            #[cfg(unix)]
            client: Client::builder(TokioExecutor::new()).build(UnixConnector),
        }
    }

    // One budget covers connecting, receiving headers and draining the body.
    // Dropping the future cancels the wait. Never retry a possibly applied write.
    async fn do_request(
        &self,
        method: &str,
        path: &str,
        body: Option<Vec<u8>>,
        budget: Duration,
    ) -> Result<hyper::body::Bytes, ChimeraError> {
        tokio::time::timeout(budget, self.exchange(method, path, body))
            .await
            .map_err(|_| ChimeraError::Runtime {
                details: format!(
                    "controller {method} timed out after {} ms",
                    budget.as_millis()
                ),
            })?
    }

    async fn exchange(
        &self,
        method: &str,
        path: &str,
        body: Option<Vec<u8>>,
    ) -> Result<hyper::body::Bytes, ChimeraError> {
        #[cfg(unix)]
        {
            let uri: hyper::Uri = UnixUri::new(&self.socket_path, path).into();

            let request_builder = Request::builder()
                .uri(uri)
                .method(method)
                .header("Content-Type", "application/json");

            let request = if let Some(body_data) = body {
                request_builder
                    .body(Full::new(Bytes::from(body_data)))
                    .map_err(|error| ChimeraError::Runtime {
                        details: format!("failed to build request with body: {error}"),
                    })?
            } else {
                request_builder
                    .body(Full::new(Bytes::new()))
                    .map_err(|error| ChimeraError::Runtime {
                        details: format!("failed to build request: {error}"),
                    })?
            };

            let response = self
                .client
                .request(request)
                .await
                .map_err(|error| ChimeraError::Runtime {
                    details: format!("controller request failed: {error}"),
                })
                .inspect_err(|error| tracing::error!("{error}"))?;

            if !response.status().is_success() {
                tracing::error!("controller http status error: {}", response.status());
                return Err(ChimeraError::Runtime {
                    details: format!("controller http status error: {}", response.status()),
                });
            }

            response
                .into_body()
                .collect()
                .await
                .map_err(|error| ChimeraError::Runtime {
                    details: format!("failed to read controller response: {error}"),
                })
                .map(|body| body.to_bytes())
        }
        #[cfg(not(unix))]
        {
            let _ = (method, path, body);
            Err(ChimeraError::Runtime {
                details: "unix domain socket controller is unavailable on this platform"
                    .to_string(),
            })
        }
    }

    pub(crate) async fn request_no_response(
        &self,
        method: &str,
        path: &str,
        body: Option<Vec<u8>>,
    ) -> Result<(), ChimeraError> {
        self.do_request(method, path, body, request_budget(method, path))
            .await
            .map(|_| ())
    }

    pub(crate) async fn request<T>(
        &self,
        method: &str,
        path: &str,
        body: Option<Vec<u8>>,
    ) -> Result<T, ChimeraError>
    where
        T: serde::de::DeserializeOwned,
    {
        self.request_with_budget(method, path, body, request_budget(method, path))
            .await
    }

    pub(crate) async fn request_with_budget<T: serde::de::DeserializeOwned>(
        &self,
        method: &str,
        path: &str,
        body: Option<Vec<u8>>,
        budget: Duration,
    ) -> Result<T, ChimeraError> {
        let body_bytes = self.do_request(method, path, body, budget).await?;
        serde_json::from_slice(&body_bytes).map_err(|error| ChimeraError::Runtime {
            details: format!("failed to decode controller response: {error}"),
        })
    }
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};

    #[test]
    fn budgets_distinguish_telemetry_from_long_operations() {
        assert_eq!(request_budget("GET", "/memory").as_secs(), 3);
        assert_eq!(request_budget("GET", "/connections/summary").as_secs(), 3);
        assert_eq!(request_budget("PUT", "/proxies/manual").as_secs(), 5);
        assert_eq!(request_budget("PUT", "/providers/rules/list").as_secs(), 30);
        assert_eq!(request_budget("PUT", "/configs?force=true").as_secs(), 15);
    }

    #[tokio::test]
    async fn stalled_headers_and_partial_bodies_time_out_without_leaking_paths() {
        let path =
            std::env::temp_dir().join(format!("chimera-stalled-{}.sock", std::process::id()));
        let listener = tokio::net::UnixListener::bind(&path).unwrap();
        let client = ClashController::for_socket_path(path.to_string_lossy().into_owned());
        for send_headers in [false, true] {
            let server = async {
                let (mut stream, _) = listener.accept().await.unwrap();
                let mut bytes = [0; 512];
                assert!(stream.read(&mut bytes).await.unwrap() > 0);
                if send_headers {
                    stream
                        .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\n{")
                        .await
                        .unwrap();
                }
                let mut probe = [0];
                assert_eq!(stream.read(&mut probe).await.unwrap(), 0);
            };
            let request =
                client.do_request("PUT", "/proxies/private", None, Duration::from_millis(250));
            let (outcome, ()) = tokio::time::timeout(Duration::from_secs(3), async {
                tokio::join!(request, server)
            })
            .await
            .unwrap();
            let error = outcome.unwrap_err().to_string();
            assert!(error.contains("timed out"));
            assert!(!error.contains("private"));
        }
        std::fs::remove_file(path).unwrap();
    }
}
