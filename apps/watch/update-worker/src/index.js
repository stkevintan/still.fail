const TAG_RE = /^watch-v[0-9A-Za-z._-]+$/;
const FILE_RE = /^[A-Za-z0-9._-]+\.apk$/;

async function fetchFollow(url, method, range) {
  let current = url;
  for (let hop = 0; hop < 4; hop++) {
    const headers = new Headers({ "User-Agent": "stillfail-watch-update/1.0" });
    if (range) headers.set("Range", range);
    const res = await fetch(current, { method, headers, redirect: "manual" });
    if (res.status >= 300 && res.status < 400) {
      const loc = res.headers.get("Location");
      if (!loc) return res;
      current = new URL(loc, current).toString();
      continue;
    }
    return res;
  }
  return new Response("too many redirects", { status: 502 });
}

export default {
  async fetch(request, env) {
    const method = request.method;
    if (method !== "GET" && method !== "HEAD") {
      return new Response("method not allowed", { status: 405 });
    }
    const url = new URL(request.url);
    const repo = env.GITHUB_REPO || "stkevintan/still.fail";
    const latestTag = env.LATEST_TAG || "watch-latest";

    if (url.pathname === "/health") {
      return Response.json({ ok: true, repo, latestTag });
    }

    if (url.pathname === "/latest.json") {
      const upstream = `https://github.com/${repo}/releases/download/${latestTag}/latest.json`;
      const res = await fetchFollow(upstream, "GET", null);
      if (!res.ok) {
        return Response.json(
          { error: `upstream ${res.status}` },
          { status: res.status === 404 ? 404 : 502, headers: { "Cache-Control": "no-store" } },
        );
      }
      let data;
      try {
        data = await res.json();
      } catch {
        return Response.json({ error: "invalid latest.json" }, { status: 502 });
      }
      if (typeof data?.tag === "string" && TAG_RE.test(data.tag) && typeof data?.file === "string" && FILE_RE.test(data.file)) {
        data.url = `${url.origin}/apk/${encodeURIComponent(data.tag)}/${encodeURIComponent(data.file)}`;
      }
      const body = method === "HEAD" ? null : JSON.stringify(data);
      return new Response(body, {
        status: 200,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Cache-Control": "public, max-age=30",
        },
      });
    }

    const m = url.pathname.match(/^\/apk\/([^/]+)\/([^/]+)$/);
    if (m) {
      let tag, file;
      try {
        tag = decodeURIComponent(m[1]);
        file = decodeURIComponent(m[2]);
      } catch {
        return new Response("bad path", { status: 400 });
      }
      if (!TAG_RE.test(tag) || !FILE_RE.test(file)) {
        return new Response("forbidden asset", { status: 403 });
      }
      const upstream = `https://github.com/${repo}/releases/download/${encodeURIComponent(tag)}/${encodeURIComponent(file)}`;
      const range = request.headers.get("Range");
      const res = await fetchFollow(upstream, method, range);
      if (!res.ok && res.status !== 206 && res.status !== 416) {
        return new Response(`upstream ${res.status}`, { status: res.status === 404 ? 404 : 502 });
      }
      const headers = new Headers();
      for (const name of ["Content-Type", "Content-Length", "Content-Range", "Accept-Ranges", "ETag", "Last-Modified"]) {
        const v = res.headers.get(name);
        if (v) headers.set(name, v);
      }
      if (!headers.has("Content-Type")) headers.set("Content-Type", "application/vnd.android.package-archive");
      headers.set("Content-Disposition", `attachment; filename="${file}"`);
      headers.set("Cache-Control", "public, max-age=3600, immutable");
      return new Response(method === "HEAD" ? null : res.body, { status: res.status, headers });
    }

    return new Response("not found", { status: 404 });
  },
};
