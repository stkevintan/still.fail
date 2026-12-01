//! One request to a station from the command line, as the watch app makes it:
//! `probe <device key hex> <station id hex> <credential> <relay url,…> [path] [method] [body]`.
//! The credential is a member credential issued for the device key's public half
//! (`POST /v1/workspaces/:ws/credential {device}` on still.fail cloud).

fn main() {
    let a: Vec<String> = std::env::args().collect();
    if a.len() < 5 {
        eprintln!("probe <device key hex> <station id hex> <credential> <relay url,…> [path] [method] [body]");
        std::process::exit(2);
    }
    let key: [u8; 32] = hex::decode(&a[1]).unwrap().try_into().unwrap();
    let relays: Vec<String> = a[4].split(',').filter(|s| !s.is_empty()).map(String::from).collect();
    let path = a.get(5).cloned().unwrap_or_else(|| "/admin/api/chats".into());
    let method = a.get(6).cloned().unwrap_or_else(|| "GET".into());
    let body = a.get(7).cloned().unwrap_or_default().into_bytes();
    let mesh = stillfail_watch::Mesh::start(key, &relays, &[]).unwrap();
    eprintln!("device {}", stillfail_watch::Mesh::public_key(key));
    let t = std::time::Instant::now();
    let headers = serde_json::json!({ "content-type": "application/json", "stillfail-build": "0.1.0" });
    match mesh.request_blocking(&a[2], &a[3], &method, &path, headers, body) {
        Ok(reply) => {
            eprintln!("{} in {:?}", reply.head, t.elapsed());
            println!("{}", String::from_utf8_lossy(&reply.body));
        }
        Err(e) => {
            eprintln!("failed: {e}");
            std::process::exit(1);
        }
    }
}
