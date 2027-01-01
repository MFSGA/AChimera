mod android_bridge;
mod controller;
mod controller_models;
mod controller_provider_dns;
mod controller_transport;
mod core_lifecycle;
mod core_runtime;
mod core_state;
mod jni_bridge;
pub mod log;
mod profile_ui_metadata;
#[cfg(test)]
mod protocol_compat_tests;
mod runtime_config;
pub mod util;
#[cfg(test)]
mod util_tests;

#[cfg(not(target_os = "android"))]
#[global_allocator]
static GLOBAL: ::mimalloc::MiMalloc = ::mimalloc::MiMalloc;

#[cfg(target_os = "android")]
#[global_allocator]
static GLOBAL: std::alloc::System = std::alloc::System;

use clash_lib::Config as ClashConfig;
use clash_lib::config::def::{Config as ConfigDef, Port};
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use std::path::{Path, PathBuf};
use std::sync::Once;
#[cfg(test)]
use std::sync::atomic::AtomicBool;
use std::sync::atomic::Ordering;
use tracing::info;

static INIT: Once = Once::new();

use core_runtime::{start_core_internal, stop_core_internal};
use core_state::INSTANCE;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum ChimeraError {
    #[error("{details}")]
    Runtime { details: String },
}

#[derive(uniffi::Record)]
pub struct ProfileOverride {
    pub tun_fd: i32,
    pub log_file_path: String,

    #[uniffi(default = true)]
    pub tun_enabled: bool,

    #[uniffi(default = true)]
    pub dns_hijacking: bool,

    #[uniffi(default = false)]
    pub allow_lan: bool,

    #[uniffi(default = 7890)]
    pub mixed_port: u16,

    #[uniffi(default = None)]
    pub http_port: Option<u16>,

    #[uniffi(default = None)]
    pub socks_port: Option<u16>,

    #[uniffi(default = false)]
    pub fake_ip: bool,

    #[uniffi(default = "198.18.0.2/16")]
    pub fake_ip_range: String,

    #[uniffi(default = false)]
    pub ipv6: bool,
}

#[derive(uniffi::Record)]
pub struct ProfileProxyEndpoint {
    pub host: String,
    pub port: u16,
}

#[derive(uniffi::Record, Default)]
pub struct FinalProfile {
    #[uniffi(default = 7890)]
    pub mixed_port: u16,
}

fn runtime_error(message: impl Into<String>) -> ChimeraError {
    ChimeraError::Runtime {
        details: message.into(),
    }
}

#[cfg(test)]
use core_lifecycle::{should_notify_core_stopped, wait_for_core_ready, wait_for_worker_shutdown};
use runtime_config::validate_profile_runtime_handlers;
#[cfg(test)]
use runtime_config::{
    apply_listener_defaults, load_runtime_config, validate_runtime_proxy_handlers,
};

pub(crate) fn log_line(log_path: &Path, message: &str) {
    info!("{message}");
    let file = OpenOptions::new().append(true).create(true).open(log_path);
    let Ok(mut file) = file else {
        return;
    };
    let _ = writeln!(file, "[{message}]");
}

fn build_hello_message() -> String {
    let inst = match INSTANCE.get() {
        Some(inst) => inst,
        None => return "ffi: jni not setup".to_string(),
    };

    if inst.core_running.load(Ordering::SeqCst) {
        if let Ok(guard) = inst.core_state.lock()
            && let Some(state) = guard.as_ref()
        {
            return format!(
                "ffi: core running {} tun={} ({})",
                state.metadata.profile_name,
                state.metadata.tun_fd,
                state.metadata.work_dir.display()
            );
        }
        return "ffi: core running".to_string();
    }

    if let Some(last_error) = inst.last_error.lock().ok().and_then(|it| it.clone()) {
        return format!("ffi: core stopped ({last_error})");
    }
    "ffi: core stopped".to_string()
}

#[uniffi::export]
fn hello() -> String {
    build_hello_message()
}

#[uniffi::export]
fn run_clash(
    config_path: String,
    work_dir: String,
    over: ProfileOverride,
) -> Result<FinalProfile, ChimeraError> {
    let tun_fd = over.tun_fd;
    start_core_internal(config_path, work_dir, tun_fd, over).map_err(runtime_error)
}

#[uniffi::export]
fn verify_config(config_path: String) -> Result<String, ChimeraError> {
    let path = PathBuf::from(&config_path);
    let profile_content = fs::read_to_string(&path)
        .map_err(|error| runtime_error(format!("failed to read config file: {error}")))?;

    if profile_content.trim().is_empty() {
        return Err(runtime_error("config file is empty"));
    }

    let _config = ClashConfig::File(config_path)
        .try_parse()
        .map_err(|error| runtime_error(format!("invalid config: {error}")))?;
    validate_profile_runtime_handlers(&path)
        .map_err(|error| runtime_error(format!("invalid runtime config: {error}")))?;

    Ok("Config is valid".to_string())
}

#[uniffi::export]
fn get_profile_proxy_endpoint(
    config_path: String,
    fallback: u16,
) -> Result<Option<ProfileProxyEndpoint>, ChimeraError> {
    let path = PathBuf::from(config_path);
    let config = ConfigDef::try_from(path).map_err(|error| {
        runtime_error(format!(
            "failed to parse profile for proxy endpoint: {error}"
        ))
    })?;
    let port = config.mixed_port.map(|Port(port)| port).unwrap_or(fallback);
    if port == 0 {
        return Ok(None);
    }

    let host = match config.bind_address.0 {
        IpAddr::V4(address) if address.is_unspecified() => Ipv4Addr::LOCALHOST.to_string(),
        IpAddr::V6(address) if address.is_unspecified() => Ipv6Addr::LOCALHOST.to_string(),
        address => address.to_string(),
    };

    Ok(Some(ProfileProxyEndpoint { host, port }))
}

#[uniffi::export]
fn read_ui_subtitle_pattern(config_path: String) -> Option<String> {
    profile_ui_metadata::read_ui_subtitle_pattern(Path::new(&config_path))
}

#[uniffi::export]
fn shutdown() -> Result<(), ChimeraError> {
    stop_core_internal().map_err(runtime_error)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Duration;
    use tokio::time::sleep;

    fn profile_override() -> ProfileOverride {
        ProfileOverride {
            tun_fd: 1,
            log_file_path: "chimera.log".to_string(),
            tun_enabled: true,
            dns_hijacking: true,
            allow_lan: true,
            mixed_port: 7890,
            http_port: Some(7891),
            socks_port: Some(7892),
            fake_ip: false,
            fake_ip_range: "198.18.0.2/16".to_string(),
            ipv6: false,
        }
    }

    fn unique_temp_path(name: &str) -> PathBuf {
        std::env::temp_dir().join(format!(
            "chimera-{name}-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos(),
        ))
    }

    #[test]
    fn minimal_profile_parses_with_current_clash_dependency() {
        let profile_path = unique_temp_path("compatible-profile.yaml");
        fs::write(
            &profile_path,
            "mixed-port: 7890\nproxies: []\nproxy-groups: []\nrules: []\n",
        )
        .unwrap();

        let mut config = ConfigDef::try_from(profile_path).unwrap();
        let mixed_port = apply_listener_defaults(&mut config, &profile_override()).unwrap();
        let _runtime_config: clash_lib::config::RuntimeConfig = config.try_into().unwrap();

        assert_eq!(7890, mixed_port);
    }

    #[test]
    fn import_and_startup_reject_unsupported_tun_and_dns_settings() {
        let path = unique_temp_path("network-policy.yaml");
        for (settings, field) in [
            (
                "tun: {enable: true, strict-route: true}",
                "tun.strict-route",
            ),
            ("tun: {stack: mixed}", "tun.stack"),
            ("dns: {prefer-h3: false}", "dns.prefer-h3"),
            (
                "dns: {fake-ip-filter: ['geosite:cn']}",
                "dns.fake-ip-filter",
            ),
            (
                "dns: {default-nameserver: ['1.1.1.1#proxy=PROXY']}",
                "dns.default-nameserver",
            ),
            ("dns: {respect-rules: true}", "dns.proxy-server-nameserver"),
        ] {
            let profile = format!("mixed-port: 7890\nproxies: []\nrules: []\n{settings}\n");
            fs::write(&path, &profile).unwrap();
            let import = verify_config(path.to_string_lossy().into_owned()).unwrap_err();
            let startup = load_runtime_config(&path, &profile_override())
                .err()
                .expect("startup should reject the same profile as import");
            assert!(import.to_string().contains(field), "{import}");
            assert!(startup.contains(field), "{startup}");
            assert_eq!(fs::read_to_string(&path).unwrap(), profile);
        }
        fs::remove_file(path).unwrap();
    }

    #[test]
    fn import_and_startup_preserve_overlapping_dns_policy_order() {
        let path = unique_temp_path("dns-policy.yaml");
        for (first, second) in [
            ("+.example.com", "example.com"),
            ("example.com", "+.example.com"),
        ] {
            let profile = format!(
                "dns:\n  nameserver-policy:\n    '{first}': 1.1.1.1\n    '{second}': 9.9.9.9\n"
            );
            fs::write(&path, &profile).unwrap();
            verify_config(path.to_string_lossy().into_owned()).unwrap();
            let (config, _) = load_runtime_config(&path, &profile_override()).unwrap();
            let selectors = config.dns.nameserver_policy.keys().map(String::as_str);
            assert!(selectors.eq([first, second]));
            assert_eq!(fs::read_to_string(&path).unwrap(), profile);
        }
        fs::remove_file(path).unwrap();
    }

    #[test]
    fn import_and_startup_accept_doh3_listener_config() {
        let path = unique_temp_path("doh3-listener.yaml");
        fs::write(
            &path,
            "dns:\n  listen:\n    doh3: {addr: '127.0.0.1:8443', ca-cert: server.crt, ca-key: server.key}\n",
        )
        .unwrap();
        verify_config(path.to_string_lossy().into_owned()).unwrap();
        let (config, _) = load_runtime_config(&path, &profile_override()).unwrap();
        assert_eq!(
            config.dns.listen.doh3.unwrap().addr.to_string(),
            "127.0.0.1:8443"
        );
        fs::remove_file(path).unwrap();
    }

    #[test]
    fn profile_proxy_endpoint_uses_profile_bind_address_and_fallback_port() {
        let profile_path = unique_temp_path("mixed-port");
        fs::write(
            &profile_path,
            "mixed-port: 9123\nbind-address: 192.168.1.20\nproxies: []\nproxy-groups: []\nrules: []\n",
        )
        .unwrap();

        let endpoint = get_profile_proxy_endpoint(profile_path.to_string_lossy().to_string(), 7890)
            .unwrap()
            .unwrap();
        assert_eq!("192.168.1.20", endpoint.host);
        assert_eq!(9123, endpoint.port);

        fs::write(
            &profile_path,
            "bind-address: \"*\"\nproxies: []\nproxy-groups: []\nrules: []\n",
        )
        .unwrap();
        let endpoint = get_profile_proxy_endpoint(profile_path.to_string_lossy().to_string(), 7890)
            .unwrap()
            .unwrap();
        assert_eq!("127.0.0.1", endpoint.host);
        assert_eq!(7890, endpoint.port);
        let _ = fs::remove_file(profile_path);
    }

    #[test]
    fn dynamic_mixed_port_skips_system_proxy_endpoint() {
        let profile_path = unique_temp_path("dynamic-mixed-port");
        fs::write(
            &profile_path,
            "mixed-port: 0\nproxies: []\nproxy-groups: []\nrules: []\n",
        )
        .unwrap();

        assert!(
            get_profile_proxy_endpoint(profile_path.to_string_lossy().to_string(), 7890)
                .unwrap()
                .is_none()
        );
        let _ = fs::remove_file(profile_path);
    }

    #[test]
    fn invalid_profile_reports_parse_error() {
        let profile_path = unique_temp_path("invalid-profile.yaml");
        fs::write(&profile_path, "mixed-port: [invalid").unwrap();

        let error = load_runtime_config(&profile_path, &profile_override())
            .err()
            .expect("invalid profile should fail");

        assert!(error.contains("failed to parse profile"));
        assert!(error.contains(profile_path.to_string_lossy().as_ref()));
        let _ = fs::remove_file(profile_path);
    }

    #[test]
    fn explicit_listeners_respect_both_android_and_profile_lan_restrictions() {
        let path = unique_temp_path("listener-lan.yaml");
        fs::write(
            &path,
            r#"allow-lan: true
listeners:
  - {type: tunnel, name: shared, listen: 0.0.0.0, port: 19876, network: [tcp], target: '127.0.0.1:8080', allow-lan: true}
  - {type: tunnel, name: local, listen: 0.0.0.0, port: 19877, network: [udp], target: '127.0.0.1:8081', allow-lan: false}
"#,
        )
        .unwrap();
        for allow_lan in [false, true] {
            let mut over = profile_override();
            over.allow_lan = allow_lan;
            let (config, _) = load_runtime_config(&path, &over).unwrap();
            let permits_lan = |name| {
                config
                    .listeners
                    .iter()
                    .map(|listener| listener.common_opts())
                    .find(|opts| opts.name == name)
                    .unwrap()
                    .allow_lan
            };
            assert_eq!(permits_lan("shared"), allow_lan);
            assert!(!permits_lan("local"));
        }
        fs::remove_file(path).unwrap();
    }

    #[test]
    fn listener_defaults_preserve_profile_ports() {
        let mut config = ConfigDef {
            mixed_port: Some(Port(9000)),
            port: Some(Port(9001)),
            socks_port: Some(Port(9002)),
            ..Default::default()
        };

        let mixed_port = apply_listener_defaults(&mut config, &profile_override()).unwrap();

        assert_eq!(9000, mixed_port);
        assert!(matches!(config.mixed_port, Some(Port(9000))));
        assert!(matches!(config.port, Some(Port(9001))));
        assert!(matches!(config.socks_port, Some(Port(9002))));
        assert_eq!(Some(true), config.allow_lan);
    }

    #[test]
    fn listener_defaults_fill_missing_profile_ports() {
        let mut config = ConfigDef::default();

        let mixed_port = apply_listener_defaults(&mut config, &profile_override()).unwrap();

        assert_eq!(7890, mixed_port);
        assert!(matches!(config.mixed_port, Some(Port(7890))));
        assert!(matches!(config.port, Some(Port(7891))));
        assert!(matches!(config.socks_port, Some(Port(7892))));
    }

    #[test]
    fn listener_defaults_reject_zero_for_missing_port() {
        let mut config = ConfigDef::default();
        let mut over = profile_override();
        over.mixed_port = 0;

        let error = apply_listener_defaults(&mut config, &over).unwrap_err();

        assert_eq!("mixed port must be between 1 and 65535", error);
    }

    #[test]
    fn listener_defaults_ignore_invalid_fallback_when_profile_has_value() {
        let mut config = ConfigDef {
            mixed_port: Some(Port(9000)),
            ..Default::default()
        };
        let mut over = profile_override();
        over.mixed_port = 0;

        let mixed_port = apply_listener_defaults(&mut config, &over).unwrap();

        assert_eq!(9000, mixed_port);
    }

    #[test]
    fn listener_defaults_validate_only_missing_optional_ports() {
        let mut config = ConfigDef {
            mixed_port: Some(Port(9000)),
            port: Some(Port(9001)),
            ..Default::default()
        };
        let mut over = profile_override();
        over.http_port = Some(0);
        over.socks_port = Some(0);

        let error = apply_listener_defaults(&mut config, &over).unwrap_err();

        assert_eq!("socks port must be between 1 and 65535", error);
        assert!(matches!(config.port, Some(Port(9001))));
    }

    #[test]
    fn readiness_reports_worker_failure() {
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();
        let socket_path = std::env::temp_dir().join("chimera-readiness-missing.sock");

        let error = runtime.block_on(async {
            let ready = AtomicBool::new(false);
            let mut worker = tokio::spawn(async { Err("startup failed".to_string()) });
            wait_for_core_ready(&socket_path, &mut worker, &ready, Duration::from_secs(1))
                .await
                .unwrap_err()
        });

        assert_eq!("startup failed", error);
    }

    #[test]
    fn readiness_propagates_listener_port_conflict() {
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();
        let socket_path = unique_temp_path("port-conflict.sock");

        let error = runtime.block_on(async {
            let occupied = tokio::net::TcpListener::bind(("127.0.0.1", 0))
                .await
                .unwrap();
            let address = occupied.local_addr().unwrap();
            let ready = AtomicBool::new(false);
            let mut worker = tokio::spawn(async move {
                tokio::net::TcpListener::bind(address)
                    .await
                    .map(|_| ())
                    .map_err(|error| format!("failed to bind mixed-port {address}: {error}"))
            });

            wait_for_core_ready(&socket_path, &mut worker, &ready, Duration::from_secs(1))
                .await
                .unwrap_err()
        });

        assert!(error.contains("failed to bind mixed-port"));
    }

    #[cfg(unix)]
    #[test]
    fn readiness_accepts_connectable_controller_socket() {
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();
        let socket_path = std::env::temp_dir().join(format!(
            "chimera-readiness-{}-{}.sock",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos(),
        ));

        runtime.block_on(async {
            let listener = tokio::net::UnixListener::bind(&socket_path).unwrap();
            let ready = AtomicBool::new(false);
            let mut worker = tokio::spawn(async {
                std::future::pending::<()>().await;
                Ok(())
            });

            wait_for_core_ready(&socket_path, &mut worker, &ready, Duration::from_secs(1))
                .await
                .unwrap();
            assert!(ready.load(Ordering::SeqCst));

            worker.abort();
            drop(listener);
        });
        let _ = std::fs::remove_file(socket_path);
    }

    #[test]
    fn core_exit_notification_only_runs_after_ready() {
        let notify_exit = AtomicBool::new(false);

        assert!(!should_notify_core_stopped(&notify_exit));
        notify_exit.store(true, Ordering::SeqCst);
        assert!(should_notify_core_stopped(&notify_exit));
        notify_exit.store(false, Ordering::SeqCst);
        assert!(!should_notify_core_stopped(&notify_exit));
    }

    #[test]
    fn shutdown_waits_for_worker_completion() {
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();

        runtime.block_on(async {
            let worker = tokio::spawn(async {
                sleep(Duration::from_millis(10)).await;
                Ok(())
            });

            wait_for_worker_shutdown(worker, Duration::from_secs(1))
                .await
                .unwrap();
        });
    }

    #[test]
    fn shutdown_accepts_worker_error_after_exit() {
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();

        runtime.block_on(async {
            let worker = tokio::spawn(async { Err("runtime failed".to_string()) });

            wait_for_worker_shutdown(worker, Duration::from_secs(1))
                .await
                .unwrap();
        });
    }

    #[test]
    fn shutdown_aborts_worker_after_timeout() {
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();

        let error = runtime.block_on(async {
            let worker = tokio::spawn(async {
                std::future::pending::<()>().await;
                Ok(())
            });

            wait_for_worker_shutdown(worker, Duration::from_millis(10))
                .await
                .unwrap_err()
        });

        assert!(error.contains("timed out waiting for clash core shutdown"));
    }
}

uniffi::setup_scaffolding!("chimera_ffi");
