//! The watch app's link to stations (apps/watch/README.md), without the TypeScript core: one iroh endpoint with the
//! device's key, a connection per station opened with the member credential, and requests in the station's admin
//! protocol (station/src/mesh/serve.ts; client/core-ts/src/mesh.ts is the core's side):
//!
//! - ALPN `stillfail/admin/1`; the first bi-stream is the control stream: `{"credential", "protocol": 2}` lines, each
//!   answered `{ok: true, …}` or `{error, code?}`, sent again every RENEW to keep the link.
//! - Every further bi-stream is one request: a JSON head line `{method, path, headers}`, then the body, the send side
//!   finished; the reply a JSON head line `{status, headers}`, then the body to the stream's end.
//!
//! The app reaches it through `fail.still.watch.Native` (JNI, at the end); `Mesh` is usable from Rust as well
//! (examples/probe.rs).

use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use iroh::endpoint::{Connection, RecvStream, SendStream, presets::Minimal};
use iroh::{Endpoint, EndpointAddr, EndpointId, RelayMode, RelayUrl, SecretKey};
use serde_json::{Value, json};
use tokio::io::AsyncReadExt;

pub const ALPN: &[u8] = b"stillfail/admin/1";
const PROTOCOL: u64 = 2;
const RENEW: Duration = Duration::from_secs(5 * 60);
const DIAL_TIMEOUT: Duration = Duration::from_secs(25);
const REQUEST_TIMEOUT: Duration = Duration::from_secs(40);
const MAX_REPLY: usize = 16 << 20;
const MAX_LINE: usize = 1 << 20;

fn err(e: impl std::fmt::Display) -> String {
    e.to_string()
}

struct Link {
    conn: Connection,
    /// The credential the link was last given; a newer one is presented on the control stream.
    credential: Arc<Mutex<String>>,
    control: Arc<tokio::sync::Mutex<SendStream>>,
}

pub struct Mesh {
    runtime: tokio::runtime::Runtime,
    endpoint: Endpoint,
    relays: Vec<RelayUrl>,
    /// A slot per station: its link, dialled while the slot is held, so a station slow to reach holds up no other.
    links: Mutex<HashMap<String, Slot>>,
}

type Slot = Arc<tokio::sync::Mutex<Option<Link>>>;

pub struct Reply {
    pub head: Value,
    pub body: Vec<u8>,
}

impl Mesh {
    /// The endpoint, with the device's key, homed on `relays` (still.fail cloud's `relay_urls`), with `entries`
    /// (`relay_entries`: `(entry, relay)`, other ways onto a relay), and the DHT to learn which relay a station is on.
    pub fn start(key: [u8; 32], relays: &[String], entries: &[(String, String)]) -> Result<Mesh, String> {
        let runtime = tokio::runtime::Builder::new_multi_thread().worker_threads(2).enable_all().build().map_err(err)?;
        let relays: Vec<RelayUrl> = relays.iter().map(|u| u.parse().map_err(err)).collect::<Result<_, String>>()?;
        let entries: Vec<(RelayUrl, RelayUrl)> =
            entries.iter().map(|(e, r)| Ok((e.parse().map_err(err)?, r.parse().map_err(err)?))).collect::<Result<_, String>>()?;
        let map = iroh::RelayMap::from_iter(relays.iter().map(|relay| {
            iroh::RelayConfig::from(relay.clone())
                .with_entries(entries.iter().filter(|(_, target)| target == relay).map(|(entry, _)| entry.clone()))
        }));
        let endpoint = runtime.block_on(async {
            let mut builder = Endpoint::builder(Minimal)
                .secret_key(SecretKey::from_bytes(&key))
                .relay_mode(if relays.is_empty() { RelayMode::Disabled } else { RelayMode::Custom(map) });
            if !relays.is_empty() {
                builder = builder.address_lookup(iroh_mainline_address_lookup::DhtAddressLookup::builder().no_publish());
            }
            builder.bind().await.map_err(err)
        })?;
        Ok(Mesh { runtime, endpoint, relays, links: Mutex::new(HashMap::new()) })
    }

    /// The device's id as stations and still.fail cloud know it: the endpoint's public key, hex.
    pub fn public_key(key: [u8; 32]) -> String {
        hex::encode(SecretKey::from_bytes(&key).public().as_bytes())
    }

    /// One request to `station` (its id, hex), blocking: what the app's IO threads call.
    pub fn request_blocking(&self, station: &str, credential: &str, method: &str, path: &str, headers: Value, body: Vec<u8>) -> Result<Reply, String> {
        self.runtime.block_on(async {
            tokio::time::timeout(REQUEST_TIMEOUT, self.request(station, credential, method, path, headers, body))
                .await
                .map_err(|_| "the station did not answer in time".to_string())?
        })
    }

    pub async fn request(&self, station: &str, credential: &str, method: &str, path: &str, headers: Value, body: Vec<u8>) -> Result<Reply, String> {
        let conn = self.link(station, credential).await?;
        match Self::exchange(&conn, method, path, &headers, &body).await {
            Ok(reply) => Ok(reply),
            Err(e) => {
                // A link gone stale (the network changed under it): dial again once.
                if conn.close_reason().is_none() {
                    return Err(e);
                }
                *self.slot(station).lock().await = None;
                let conn = self.link(station, credential).await?;
                Self::exchange(&conn, method, path, &headers, &body).await
            }
        }
    }

    /// Every link dropped: the next request dials again (the network changed).
    pub fn reset(&self) {
        self.runtime.block_on(async {
            let slots: Vec<Slot> = self.links.lock().unwrap().drain().map(|(_, slot)| slot).collect();
            for slot in slots {
                if let Some(link) = slot.lock().await.take() {
                    link.conn.close(0u32.into(), b"reset");
                }
            }
            self.endpoint.network_change().await;
        });
    }

    async fn exchange(conn: &Connection, method: &str, path: &str, headers: &Value, body: &[u8]) -> Result<Reply, String> {
        let (mut send, mut recv) = conn.open_bi().await.map_err(err)?;
        let mut head = serde_json::to_vec(&json!({ "method": method, "path": path, "headers": headers })).map_err(err)?;
        head.push(b'\n');
        send.write_all(&head).await.map_err(err)?;
        send.write_all(body).await.map_err(err)?;
        send.finish().map_err(err)?;
        let mut all = Vec::new();
        (&mut recv).take(MAX_REPLY as u64 + 1).read_to_end(&mut all).await.map_err(err)?;
        if all.len() > MAX_REPLY {
            return Err("the reply is too large".into());
        }
        let at = all.iter().position(|b| *b == b'\n').ok_or("the reply has no head")?;
        let head: Value = serde_json::from_slice(&all[..at]).map_err(err)?;
        Ok(Reply { head, body: all[at + 1..].to_vec() })
    }

    /// Dials `station` ahead of its first request (the app starting): blocking.
    pub fn connect_blocking(&self, station: &str, credential: &str) -> Result<(), String> {
        self.runtime.block_on(async {
            tokio::time::timeout(REQUEST_TIMEOUT, self.link(station, credential))
                .await
                .map_err(|_| "the station could not be reached".to_string())?
                .map(|_| ())
        })
    }

    fn slot(&self, station: &str) -> Slot {
        self.links.lock().unwrap().entry(station.to_string()).or_default().clone()
    }

    async fn link(&self, station: &str, credential: &str) -> Result<Connection, String> {
        let slot = self.slot(station);
        let mut held = slot.lock().await;
        if let Some(link) = held.as_ref() {
            if link.conn.close_reason().is_none() {
                let stale = *link.credential.lock().unwrap() != credential;
                if stale {
                    *link.credential.lock().unwrap() = credential.to_string();
                    let mut control = link.control.lock().await;
                    let _ = control.write_all(&hello(credential)).await;
                }
                return Ok(link.conn.clone());
            }
            *held = None;
        }
        let id: [u8; 32] = hex::decode(station).map_err(err)?.try_into().map_err(|_| "the station's id is not 32 bytes".to_string())?;
        let mut addr = EndpointAddr::new(EndpointId::from_bytes(&id).map_err(err)?);
        for relay in &self.relays {
            addr = addr.with_relay_url(relay.clone());
        }
        let conn = tokio::time::timeout(DIAL_TIMEOUT, self.endpoint.connect(addr, ALPN))
            .await
            .map_err(|_| "the station could not be reached".to_string())?
            .map_err(err)?;
        let (mut send, mut recv) = conn.open_bi().await.map_err(err)?;
        send.write_all(&hello(credential)).await.map_err(err)?;
        let answer = read_line(&mut recv).await?.ok_or("the station closed the link")?;
        let answer: Value = serde_json::from_slice(&answer).map_err(err)?;
        if answer.get("ok").and_then(Value::as_bool) != Some(true) {
            let code = answer.get("code").and_then(Value::as_str).unwrap_or("");
            let why = answer.get("error").and_then(Value::as_str).unwrap_or("refused");
            return Err(if code.is_empty() { format!("credential refused: {why}") } else { format!("credential refused ({code}): {why}") });
        }
        let credential = Arc::new(Mutex::new(credential.to_string()));
        let control = Arc::new(tokio::sync::Mutex::new(send));
        // The control stream's answers read (and dropped) as they come; the credential presented again every RENEW.
        let renew = (conn.clone(), credential.clone(), control.clone());
        self.runtime.spawn(async move {
            while let Ok(Some(_)) = read_line(&mut recv).await {}
        });
        self.runtime.spawn(async move {
            let (conn, credential, control) = renew;
            loop {
                tokio::select! {
                    _ = conn.closed() => return,
                    _ = tokio::time::sleep(RENEW) => {
                        let line = hello(&credential.lock().unwrap().clone());
                        if control.lock().await.write_all(&line).await.is_err() {
                            return;
                        }
                    }
                }
            }
        });
        *held = Some(Link { conn: conn.clone(), credential, control });
        Ok(conn)
    }
}

fn hello(credential: &str) -> Vec<u8> {
    let mut line = serde_json::to_vec(&json!({ "credential": credential, "protocol": PROTOCOL })).unwrap();
    line.push(b'\n');
    line
}

/// One line of `recv` (without its `\n`), read a byte at a time so nothing past it is taken; None at the end.
async fn read_line(recv: &mut RecvStream) -> Result<Option<Vec<u8>>, String> {
    let mut line = Vec::new();
    let mut byte = [0u8; 1];
    loop {
        match recv.read(&mut byte).await.map_err(err)? {
            None | Some(0) => return Ok(if line.is_empty() { None } else { Some(line) }),
            Some(_) if byte[0] == b'\n' => return Ok(Some(line)),
            Some(_) => {
                line.push(byte[0]);
                if line.len() > MAX_LINE {
                    return Err("a control line is too long".into());
                }
            }
        }
    }
}

// --- JNI: fail.still.watch.Native ---

mod jni_api {
    use super::*;
    use jni::JNIEnv;
    use jni::objects::{JByteArray, JClass, JString};
    use jni::sys::{jboolean, jbyteArray, jstring};
    use std::sync::OnceLock;

    static MESH: OnceLock<Mutex<Option<Arc<Mesh>>>> = OnceLock::new();

    fn mesh() -> Option<Arc<Mesh>> {
        MESH.get_or_init(|| Mutex::new(None)).lock().unwrap().clone()
    }

    fn key_of(env: &mut JNIEnv, key: &JByteArray) -> Result<[u8; 32], String> {
        env.convert_byte_array(key).map_err(err)?.try_into().map_err(|_| "the key is not 32 bytes".to_string())
    }

    fn string(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
        Ok(env.get_string(s).map_err(err)?.into())
    }

    fn throw(env: &mut JNIEnv, why: &str) {
        let _ = env.throw_new("java/io/IOException", why);
    }

    /// `relays`: `{"relays": [url…], "entries": [{"entry", "relay"}…]}`. Starts the endpoint once; later calls keep it.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_fail_still_watch_Native_start(mut env: JNIEnv, _: JClass, key: JByteArray, relays: JString) -> jboolean {
        let started = (|| -> Result<(), String> {
            let cell = MESH.get_or_init(|| Mutex::new(None));
            if cell.lock().unwrap().is_some() {
                return Ok(());
            }
            let key = key_of(&mut env, &key)?;
            let config: Value = serde_json::from_str(&string(&mut env, &relays)?).map_err(err)?;
            let urls: Vec<String> =
                config.get("relays").and_then(Value::as_array).into_iter().flatten().filter_map(|u| u.as_str().map(String::from)).collect();
            let entries: Vec<(String, String)> = config
                .get("entries")
                .and_then(Value::as_array)
                .into_iter()
                .flatten()
                .filter_map(|e| Some((e.get("entry")?.as_str()?.to_string(), e.get("relay")?.as_str()?.to_string())))
                .collect();
            let mesh = Mesh::start(key, &urls, &entries)?;
            *cell.lock().unwrap() = Some(Arc::new(mesh));
            Ok(())
        })();
        match started {
            Ok(()) => 1,
            Err(why) => {
                throw(&mut env, &why);
                0
            }
        }
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_fail_still_watch_Native_publicKey(mut env: JNIEnv, _: JClass, key: JByteArray) -> jstring {
        match key_of(&mut env, &key) {
            Ok(key) => env.new_string(Mesh::public_key(key)).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
            Err(why) => {
                throw(&mut env, &why);
                std::ptr::null_mut()
            }
        }
    }

    /// The reply as one byte array: its head's JSON, `\n`, its body.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_fail_still_watch_Native_request(
        mut env: JNIEnv,
        _: JClass,
        station: JString,
        credential: JString,
        method: JString,
        path: JString,
        headers: JString,
        body: JByteArray,
    ) -> jbyteArray {
        let out = (|| -> Result<Vec<u8>, String> {
            let mesh = mesh().ok_or("not started")?;
            let station = string(&mut env, &station)?;
            let credential = string(&mut env, &credential)?;
            let method = string(&mut env, &method)?;
            let path = string(&mut env, &path)?;
            let headers: Value = serde_json::from_str(&string(&mut env, &headers)?).map_err(err)?;
            let body = if body.is_null() { Vec::new() } else { env.convert_byte_array(&body).map_err(err)? };
            let reply = mesh.request_blocking(&station, &credential, &method, &path, headers, body)?;
            let mut out = serde_json::to_vec(&reply.head).map_err(err)?;
            out.push(b'\n');
            out.extend_from_slice(&reply.body);
            Ok(out)
        })();
        match out.and_then(|bytes| env.byte_array_from_slice(&bytes).map_err(err)) {
            Ok(array) => array.into_raw(),
            Err(why) => {
                throw(&mut env, &why);
                std::ptr::null_mut()
            }
        }
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_fail_still_watch_Native_connect(mut env: JNIEnv, _: JClass, station: JString, credential: JString) {
        let done = (|| -> Result<(), String> {
            let mesh = mesh().ok_or("not started")?;
            let station = string(&mut env, &station)?;
            let credential = string(&mut env, &credential)?;
            mesh.connect_blocking(&station, &credential)
        })();
        if let Err(why) = done {
            throw(&mut env, &why);
        }
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_fail_still_watch_Native_reset(_: JNIEnv, _: JClass) {
        if let Some(mesh) = mesh() {
            mesh.reset();
        }
    }
}
