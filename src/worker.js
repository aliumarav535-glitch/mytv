/**
 * Cloudflare Worker: IPTV 树形智能流媒体播放中心 (智能端口检测与体验增强版)
 */

// ==================== 配置区 ====================
const DEFAULT_AUTH_PASSWORD = "0516";
const M3U_SOURCE_URL = "https://raw.githubusercontent.com/atsushi444/iptv/main/adult.m3u";
const TARGET_GROUPS = ["PRIVADO", "ADULTO"];

const DEAD_HOST_PATTERNS = [
  "31.43.191.125",
  "conecdg.me",
  "a0bn5xro.rostelekom.xyz",
  "u.vipl.one"
];

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    const authPassword = (env && env.AUTH_PASSWORD) || DEFAULT_AUTH_PASSWORD;

    if (url.pathname === "/mpegts.js") {
      return fetchCdnAsset("https://cdn.jsdelivr.net/npm/mpegts.js@1.7.3/dist/mpegts.js", "application/javascript");
    }
    if (url.pathname === "/hls.js") {
      return fetchCdnAsset("https://cdn.jsdelivr.net/npm/hls.js@1.5.8/dist/hls.min.js", "application/javascript");
    }

    if (url.pathname === "/api/network-info") {
      const cf = request.cf || {};
      return new Response(JSON.stringify({
        ip: request.headers.get("CF-Connecting-IP") || "",
        colo: cf.colo || "Unknown",
        asn: cf.asn || "",
        isp: cf.asOrganization || "未知运营商",
        city: cf.city || "",
        region: cf.region || "",
        httpProtocol: cf.httpProtocol || ""
      }), {
        headers: { "Content-Type": "application/json; charset=utf-8" }
      });
    }

    if (url.pathname === "/api/speedtest-chunk") {
      const sizeMb = Math.min(10, Math.max(1, parseInt(url.searchParams.get("size") || "2", 10)));
      const chunk = new Uint8Array(sizeMb * 1024 * 1024);
      return new Response(chunk, {
        headers: {
          "Content-Type": "application/octet-stream",
          "Cache-Control": "no-cache, no-store, must-revalidate",
          "Access-Control-Allow-Origin": "*"
        }
      });
    }

    if (url.pathname === "/api/verify" && request.method === "POST") {
      try {
        const body = await request.json();
        if (body.password === authPassword) {
          return new Response(JSON.stringify({ success: true }), {
            headers: {
              "Content-Type": "application/json",
              "Set-Cookie": `auth_token=${encodeURIComponent(authPassword)}; Path=/; Max-Age=2592000; SameSite=Lax; HttpOnly; Secure`
            }
          });
        }
      } catch (e) {}
      return new Response(JSON.stringify({ success: false, msg: "密码错误" }), {
        status: 401,
        headers: { "Content-Type": "application/json" }
      });
    }

    const isAuthed = checkAuth(request, url, authPassword);

    if (url.pathname === "/login") {
      if (request.method === "POST") {
        let pwd = "";
        const cType = (request.headers.get("Content-Type") || "").toLowerCase();
        try {
          if (cType.includes("application/x-www-form-urlencoded")) {
            const formData = await request.formData();
            pwd = formData.get("password") || "";
          } else if (cType.includes("application/json")) {
            const body = await request.json();
            pwd = body.password || "";
          } else {
            const text = await request.text();
            const params = new URLSearchParams(text);
            pwd = params.get("password") || "";
          }
        } catch (e) {}

        if (pwd === authPassword) {
          const clientOrigin = getClientOrigin(request);
          return new Response(null, {
            status: 302,
            headers: {
              "Location": `${clientOrigin}/?pwd=${encodeURIComponent(authPassword)}&t=${Date.now()}`,
              "Set-Cookie": `auth_token=${encodeURIComponent(authPassword)}; Path=/; Max-Age=2592000; SameSite=Lax; HttpOnly; Secure`,
              "Cache-Control": "private, no-cache, no-store, must-revalidate"
            }
          });
        }
        return new Response(renderLoginPage("密码错误，请重新输入"), {
          status: 401,
          headers: {
            "Content-Type": "text/html; charset=utf-8",
            "Cache-Control": "private, no-cache, no-store, must-revalidate"
          }
        });
      }

      if (isAuthed) {
        const clientOrigin = getClientOrigin(request);
        return new Response(null, {
          status: 302,
          headers: { "Location": `${clientOrigin}/?pwd=${encodeURIComponent(authPassword)}&t=${Date.now()}` }
        });
      }
      return new Response(renderLoginPage(), {
        headers: {
          "Content-Type": "text/html; charset=utf-8",
          "Cache-Control": "private, no-cache, no-store, must-revalidate"
        }
      });
    }

    if (url.pathname === "/api/channels") {
      if (!isAuthed) {
        return new Response(JSON.stringify({ success: false, msg: "Unauthorized" }), {
          status: 401,
          headers: { "Content-Type": "application/json" }
        });
      }
      const forceRefresh = url.searchParams.get("refresh") === "1";
      const channelData = await getFilteredChannels(forceRefresh);
      return new Response(JSON.stringify(channelData), {
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Cache-Control": "public, max-age=1800"
        }
      });
    }

    if (url.pathname === "/playlist.m3u" || url.pathname === "/api/playlist.m3u" || url.pathname === "/sub.m3u") {
      if (!isAuthed) {
        return new Response("#EXTM3U\n# Unauthorized - please add ?pwd=your_password\n", {
          status: 401,
          headers: { "Content-Type": "text/plain; charset=utf-8" }
        });
      }
      const type = url.searchParams.get("type") || "direct"; // "direct" (直连源) 或 "proxy" (Worker反代源)
      const forceRefresh = url.searchParams.get("refresh") === "1";
      const channelData = await getFilteredChannels(forceRefresh);
      const workerOrigin = getClientOrigin(request);
      const m3uContent = generateM3UPlaylist(channelData, workerOrigin, authPassword, type);

      return new Response(m3uContent, {
        headers: {
          "Content-Type": "application/vnd.apple.mpegurl; charset=utf-8",
          "Content-Disposition": `inline; filename="mytv_${type}.m3u"`,
          "Cache-Control": "public, max-age=1800",
          "Access-Control-Allow-Origin": "*"
        }
      });
    }

    if (url.pathname === "/stream" || url.pathname === "/stream.ts") {
      if (!isAuthed) {
        return new Response("Unauthorized", { status: 401 });
      }
      const targetStreamUrl = url.searchParams.get("url");
      if (!targetStreamUrl) {
        return new Response("Missing target stream url", { status: 400 });
      }
      return handleStreamProxy(request, targetStreamUrl, authPassword, ctx);
    }

    if (!isAuthed) {
      return new Response(renderLoginPage(), {
        headers: {
          "Content-Type": "text/html; charset=utf-8",
          "Cache-Control": "private, no-cache, no-store, must-revalidate"
        }
      });
    }

    return new Response(renderPlayerPage(authPassword), {
      headers: {
        "Content-Type": "text/html; charset=utf-8",
        "Cache-Control": "private, no-cache, no-store, must-revalidate"
      }
    });
  }
};

function checkAuth(request, url, authPassword) {
  if (url.searchParams.get("pwd") === authPassword) return true;
  const cookie = request.headers.get("Cookie") || "";
  const match = cookie.match(/auth_token=([^;]+)/);
  if (match && decodeURIComponent(match[1]) === authPassword) return true;
  return false;
}

async function fetchCdnAsset(cdnUrl, contentType) {
  const cdnResp = await fetch(cdnUrl, {
    headers: { "User-Agent": "Mozilla/5.0" }
  });
  return new Response(cdnResp.body, {
    headers: {
      "Content-Type": contentType,
      "Cache-Control": "public, max-age=604800",
      "Access-Control-Allow-Origin": "*"
    }
  });
}

function getClientOrigin(request) {
  const fwdHost = request.headers.get("x-cdn-real-host") ||
                  request.headers.get("x-forwarded-host");
  const fwdProto = request.headers.get("x-forwarded-proto") || "https";
  if (fwdHost) {
    return `${fwdProto}://${fwdHost}`;
  }
  return new URL(request.url).origin;
}

function wrapIpToHostname(urlStr) {
  try {
    const u = new URL(urlStr);
    if (/^\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}$/.test(u.hostname)) {
      u.hostname = `${u.hostname}.sslip.io`;
      return u.href;
    }
    return urlStr;
  } catch (e) {
    return urlStr;
  }
}

async function fetchWithIpRedirect(targetUrl, method, headers, maxRedirects = 5) {
  let curUrl = wrapIpToHostname(targetUrl);
  let redirectCount = 0;

  while (redirectCount < maxRedirects) {
    const resp = await fetch(curUrl, {
      method,
      headers,
      redirect: "manual",
      signal: AbortSignal.timeout(10000)
    });

    if ([301, 302, 303, 307, 308].includes(resp.status)) {
      const loc = resp.headers.get("Location");
      if (!loc) return { response: resp, finalUrl: curUrl };

      const resolvedLoc = new URL(loc, curUrl).href;
      curUrl = wrapIpToHostname(resolvedLoc);
      redirectCount++;
      continue;
    }

    return { response: resp, finalUrl: curUrl };
  }

  return { response: await fetch(curUrl, { method, headers, redirect: "follow", signal: AbortSignal.timeout(10000) }), finalUrl: curUrl };
}

function normalizeStreamUrl(url, preferHls = true) {
  if (!url) return url;
  url = url.replace("15.204.105.50:25461", "ns1026264.ip-15-204-105.us:25461");
  url = wrapIpToHostname(url);

  // 15.204.105.50 上的松视1/2/3台与香蕉台原生为直连 MPEG-TS 流，
  // 服务端对 .m3u8 请求会直接返回 403 Forbidden，因此绝对不能强转为 .m3u8！
  if (url.includes("15.204.105.50") || url.includes("ns1026264")) {
    return url;
  }

  const xcPattern1 = /^(https?:\/\/[^\/]+)\/([a-zA-Z0-9_-]+)\/([a-zA-Z0-9_-]+)\/(\d+)$/;
  const m1 = url.match(xcPattern1);
  if (m1) {
    const ext = preferHls ? ".m3u8" : ".ts";
    return `${m1[1]}/live/${m1[2]}/${m1[3]}/${m1[4]}${ext}`;
  }

  const xcPattern2 = /^(https?:\/\/[^\/]+)\/live\/([a-zA-Z0-9_-]+)\/([a-zA-Z0-9_-]+)\/(\d+)$/;
  const m2 = url.match(xcPattern2);
  if (m2) {
    const ext = preferHls ? ".m3u8" : ".ts";
    return `${m2[1]}/live/${m2[2]}/${m2[3]}/${m2[4]}${ext}`;
  }

  return url;
}

function filterAndNormalizeChannels(channelList) {
  const result = [];
  (channelList || []).forEach(item => {
    if (!item.url || item.url.length < 10) return;
    if (DEAD_HOST_PATTERNS.some(dh => item.url.includes(dh))) return;

    if (item.url.includes("/87")) {
      result.push({
        ...item,
        name: "香蕉台 (HLS切片)",
        url: "http://ns1026264.ip-15-204-105.us:25461/live/G2s9zK2n9m/xDtwVfWM8T/87.m3u8"
      });
      return;
    }

    if (item.name === "香蕉台" || item.url.includes("/117")) {
      result.push({
        ...item,
        name: "香蕉台 (直连TS)",
        url: normalizeStreamUrl(item.url, false)
      });
      return;
    }

    // 标记 125.* 台湾源为【深度时移蓄水】频道，直连亚洲边缘，不走欧洲跨洋 VPS
    if (item.url.includes("125.227.210.55")) {
      let baseName = item.name.replace(/\s*\(.*\)/, "").trim();
      if (item.url.includes(":1009")) baseName = "麻豆传媒";
      else if (item.url.includes(":1022")) baseName = "奧視1台";
      else if (item.url.includes(":1023")) baseName = "奧視2台";
      else if (item.url.includes(":3016")) baseName = "奧視3台";
      else if (item.url.includes(":3031")) baseName = "Sex girl";

      result.push({
        ...item,
        name: `${baseName} [深度时移蓄水]`,
        url: normalizeStreamUrl(item.url, true),
        isDeepBuffer: true
      });
      return;
    }

    result.push({
      ...item,
      url: normalizeStreamUrl(item.url, true)
    });
  });
  return result;
}

async function getFilteredChannels(forceRefresh = false) {
  const cacheKey = new Request("https://internal.cache/m3u-channels-tree-v18");
  const cache = caches.default;

  if (!forceRefresh) {
    const cachedResp = await cache.match(cacheKey);
    if (cachedResp) {
      try { return await cachedResp.json(); } catch (e) {}
    }
  }

  let m3uText = "";
  try {
    const resp = await fetch(M3U_SOURCE_URL, {
      headers: { "User-Agent": "PotPlayer" }
    });
    if (resp.ok) m3uText = await resp.text();
  } catch (e) {}

  const rawGroups = parseM3UGroups(m3uText, TARGET_GROUPS);

  const validPrivado = filterAndNormalizeChannels(rawGroups.PRIVADO);
  const validAdulto = filterAndNormalizeChannels(rawGroups.ADULTO);

  const result = {
    success: true,
    groups: [
      { name: "PRIVADO", count: validPrivado.length, channels: validPrivado },
      { name: "ADULTO", count: validAdulto.length, channels: validAdulto }
    ]
  };

  try {
    await cache.put(cacheKey, new Response(JSON.stringify(result), {
      headers: { "Content-Type": "application/json", "Cache-Control": "public, max-age=3600" }
    }));
  } catch (e) {}

  return result;
}

function generateM3UPlaylist(channelData, workerOrigin, authPassword, type = "direct") {
  const lines = ['#EXTM3U name="MyTV Live Streams"'];
  if (channelData && channelData.groups) {
    channelData.groups.forEach(group => {
      const gName = group.name || "Default";
      (group.channels || []).forEach(ch => {
        let streamUrl = ch.url;
        if (type === "proxy") {
          streamUrl = `${workerOrigin}/stream?url=${encodeURIComponent(ch.url)}&pwd=${authPassword}`;
        }
        lines.push(`#EXTINF:-1 group-title="${gName}" tvg-name="${ch.name}",${ch.name}`);
        lines.push(streamUrl);
      });
    });
  }
  return lines.join("\n");
}

function parseM3UGroups(text, targetGroups) {
  const lines = text.split(/\r?\n/);
  const groups = {};
  targetGroups.forEach(g => { groups[g] = []; });

  let curMeta = null;
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (!line) continue;

    if (line.startsWith("#EXTINF:")) {
      const groupMatch = line.match(/group-title="([^"]+)"/i);
      const group = groupMatch ? groupMatch[1].trim() : "";
      if (targetGroups.includes(group)) {
        const namePart = line.includes(",") ? line.substring(line.indexOf(",") + 1).trim() : "Channel";
        curMeta = { group, name: namePart };
      } else {
        curMeta = null;
      }
    } else if (!line.startsWith("#") && curMeta) {
      groups[curMeta.group].push({ name: curMeta.name, url: line });
      curMeta = null;
    }
  }
  return groups;
}

async function handleStreamProxy(request, targetUrl, authPassword, ctx) {
  try {
    const isTsRequest = request.url.includes("/stream.ts");
    const clientRange = request.headers.get("Range");

    const effectiveUrl = normalizeStreamUrl(targetUrl, !isTsRequest);
    const upstreamHeaders = new Headers();
    upstreamHeaders.set("User-Agent", "PotPlayer");
    upstreamHeaders.set("Connection", "keep-alive");

    if (clientRange) upstreamHeaders.set("Range", clientRange);

    const { response: upstream, finalUrl } = await fetchWithIpRedirect(
      effectiveUrl,
      request.method,
      upstreamHeaders
    );

    if (!upstream.ok && upstream.status !== 206) {
      const errText = await upstream.text().catch(() => "");
      return new Response(`Upstream error: ${upstream.status} - ${errText}`, {
        status: upstream.status,
        headers: { "Access-Control-Allow-Origin": "*" }
      });
    }

    const contentType = (upstream.headers.get("Content-Type") || "").toLowerCase();
    const isM3U8 = contentType.includes("mpegurl") ||
                   effectiveUrl.toLowerCase().includes(".m3u8") ||
                   finalUrl.toLowerCase().includes(".m3u8");

    if (isM3U8) {
      const m3u8Content = await upstream.text();
      const currentOrigin = getClientOrigin(request);
      const rewritten = rewriteM3U8(m3u8Content, finalUrl, currentOrigin, authPassword);

      return new Response(rewritten, {
        status: upstream.status,
        headers: {
          "Content-Type": "application/vnd.apple.mpegurl",
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Allow-Headers": "*",
          "Access-Control-Allow-Methods": "GET, HEAD, OPTIONS",
          "Cache-Control": "no-cache, no-store, must-revalidate"
        }
      });
    }

    let responseMime = contentType;
    if (!responseMime || responseMime.includes("image") || responseMime.includes("octet-stream") || finalUrl.includes(".ts") || finalUrl.includes(".png") || !finalUrl.includes(".")) {
      responseMime = "video/mp2t";
    }

    const responseHeaders = new Headers();
    responseHeaders.set("Content-Type", responseMime);
    responseHeaders.set("Access-Control-Allow-Origin", "*");
    responseHeaders.set("Access-Control-Allow-Headers", "*");
    responseHeaders.set("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");

    const isContinuousStream = finalUrl.toLowerCase().includes("play.ts");
    const isChunk = !isM3U8 && !isContinuousStream;

    if (isChunk) {
      responseHeaders.set("Cache-Control", "public, max-age=120, s-maxage=180");
    } else {
      responseHeaders.set("Cache-Control", "no-cache, no-store, must-revalidate");
    }

    const contentRange = upstream.headers.get("Content-Range");
    if (contentRange) responseHeaders.set("Content-Range", contentRange);
    const contentLength = upstream.headers.get("Content-Length");
    if (contentLength) responseHeaders.set("Content-Length", contentLength);
    const acceptRanges = upstream.headers.get("Accept-Ranges");
    if (acceptRanges) responseHeaders.set("Accept-Ranges", acceptRanges);

    return new Response(upstream.body, {
      status: upstream.status,
      headers: responseHeaders
    });
  } catch (err) {
    return new Response(`Proxy Error: ${err.message}`, {
      status: 502,
      headers: { "Access-Control-Allow-Origin": "*" }
    });
  }
}

function rewriteM3U8(content, baseUrl, workerOrigin, authPassword) {
  const lines = content.split(/\r?\n/);
  const result = [];

  for (let i = 0; i < lines.length; i++) {
    let line = lines[i].trim();
    if (!line) { result.push(line); continue; }

    if (line.startsWith("#")) {
      line = line.replace(/URI="([^"]+)"/g, (match, subUrl) => {
        try {
          const absUrl = wrapIpToHostname(new URL(subUrl, baseUrl).href);
          return `URI="${workerOrigin}/stream?url=${encodeURIComponent(absUrl)}&pwd=${authPassword}"`;
        } catch (e) { return match; }
      });
      result.push(line);
    } else {
      try {
        const absUrl = wrapIpToHostname(new URL(line, baseUrl).href);
        result.push(`${workerOrigin}/stream?url=${encodeURIComponent(absUrl)}&pwd=${authPassword}`);
      } catch (e) { result.push(line); }
    }
  }

  return result.join("\n");
}

function renderLoginPage(errorMessage = "") {
  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no, viewport-fit=cover">
  <title>安全认证 · 影音流媒体中心</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    body {
      background: radial-gradient(circle at 50% 20%, #1e293b 0%, #0f172a 100%);
      color: #f8fafc;
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      min-height: 100vh;
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 20px;
    }
    .card {
      background: rgba(30, 41, 59, 0.75);
      backdrop-filter: blur(20px);
      border: 1px solid rgba(255, 255, 255, 0.12);
      border-radius: 24px;
      padding: 36px 30px;
      width: 100%;
      max-width: 400px;
      box-shadow: 0 25px 50px -12px rgba(0, 0, 0, 0.5);
      text-align: center;
    }
    .badge {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      background: rgba(239, 68, 68, 0.15);
      color: #ef4444;
      font-size: 13px;
      font-weight: 600;
      padding: 5px 14px;
      border-radius: 999px;
      margin-bottom: 20px;
      border: 1px solid rgba(239, 68, 68, 0.3);
    }
    h1 { font-size: 24px; font-weight: 700; margin-bottom: 8px; }
    p { font-size: 14px; color: #94a3b8; margin-bottom: 26px; }
    input {
      width: 100%;
      background: rgba(15, 23, 42, 0.6);
      border: 1px solid rgba(255, 255, 255, 0.15);
      border-radius: 14px;
      padding: 15px;
      font-size: 18px;
      text-align: center;
      color: #fff;
      letter-spacing: 6px;
      outline: none;
      margin-bottom: 18px;
    }
    input:focus { border-color: #38bdf8; box-shadow: 0 0 0 3px rgba(56, 189, 248, 0.2); }
    button {
      width: 100%;
      background: linear-gradient(135deg, #3b82f6 0%, #2563eb 100%);
      border: none;
      border-radius: 14px;
      padding: 15px;
      color: #fff;
      font-size: 16px;
      font-weight: 600;
      cursor: pointer;
    }
    .error { color: #f87171; font-size: 13px; margin-top: 14px; display: ${errorMessage ? 'block' : 'none'}; }
  </style>
</head>
<body>
  <div class="card">
    <div class="badge">SECURE LIVE</div>
    <h1>影音流媒体中心</h1>
    <p>请输入访问密码以解锁频道播放列表</p>
    <form action="/login" method="POST" id="loginForm" onsubmit="handleFormSubmit(event)">
      <input type="password" name="password" id="pwd" placeholder="输入访问密码" inputmode="numeric" maxlength="20" autofocus required />
      <button type="submit" id="btn">验证并开始播放</button>
      <div class="error" id="err">${errorMessage || '密码错误，请重新输入'}</div>
    </form>
  </div>
  <script>
    try {
      const saved = localStorage.getItem('mytv_pwd');
      if (saved && !window.location.search.includes('pwd=')) {
        window.location.href = '/?pwd=' + encodeURIComponent(saved) + '&t=' + Date.now();
      }
    } catch(e) {}

    function handleFormSubmit(e) {
      const pwd = document.getElementById('pwd').value.trim();
      if (pwd) {
        try { localStorage.setItem('mytv_pwd', pwd); } catch(err) {}
      }
    }
  </script>
</body>
</html>`;
}

function renderPlayerPage(authPassword) {
  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no, viewport-fit=cover">
  <title>正在播放 · 影音流媒体中心</title>
  <script src="/hls.js"></script>
  <script src="/mpegts.js"></script>
  <style>
    :root {
      --bg-main: #090d16;
      --bg-sidebar: #0f172a;
      --border-color: rgba(255, 255, 255, 0.08);
      --accent: #38bdf8;
      --text-main: #f8fafc;
      --text-muted: #94a3b8;
      --sidebar-width: 320px;
    }
    * { box-sizing: border-box; margin: 0; padding: 0; -webkit-tap-highlight-color: transparent; }
    body {
      background: var(--bg-main);
      color: var(--text-main);
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      height: 100vh;
      display: flex;
      flex-direction: column;
      overflow: hidden;
    }
    .navbar {
      height: 54px;
      background: var(--bg-sidebar);
      border-bottom: 1px solid var(--border-color);
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 0 16px;
      flex-shrink: 0;
      z-index: 50;
    }
    .nav-left { display: flex; align-items: center; gap: 12px; }
    .btn-toggle-menu {
      display: none;
      background: rgba(255, 255, 255, 0.08);
      border: 1px solid var(--border-color);
      color: #fff;
      width: 36px;
      height: 36px;
      border-radius: 8px;
      font-size: 18px;
      cursor: pointer;
      align-items: center;
      justify-content: center;
    }
    .brand { font-size: 15px; font-weight: 700; display: flex; align-items: center; gap: 8px; }
    .brand-badge { background: #ef4444; font-size: 10px; font-weight: 800; padding: 2px 6px; border-radius: 4px; }
    .stat-badge {
      font-size: 12px;
      background: rgba(56, 189, 248, 0.12);
      color: var(--accent);
      padding: 4px 10px;
      border-radius: 8px;
      border: 1px solid rgba(56, 189, 248, 0.25);
      font-weight: 600;
    }
    .main-layout { flex: 1; display: flex; min-height: 0; position: relative; overflow: hidden; }
    .sidebar {
      width: var(--sidebar-width);
      background: var(--bg-sidebar);
      border-right: 1px solid var(--border-color);
      display: flex;
      flex-direction: column;
      flex-shrink: 0;
      height: 100%;
      transition: transform 0.3s cubic-bezier(0.4, 0, 0.2, 1);
      z-index: 40;
    }
    .sidebar-header {
      padding: 12px;
      border-bottom: 1px solid var(--border-color);
      display: flex;
      flex-direction: column;
      gap: 8px;
      flex-shrink: 0;
    }
    .search-input {
      width: 100%;
      background: rgba(15, 23, 42, 0.8);
      border: 1px solid rgba(255, 255, 255, 0.12);
      border-radius: 8px;
      padding: 8px 12px;
      color: #fff;
      font-size: 13px;
      outline: none;
    }
    .search-input:focus { border-color: var(--accent); }
    .sidebar-actions {
      display: flex;
      align-items: center;
      justify-content: space-between;
      font-size: 12px;
      color: var(--text-muted);
    }
    .btn-text { background: transparent; border: none; color: var(--accent); cursor: pointer; font-size: 12px; padding: 2px 6px; }
    .tree-container { flex: 1; overflow-y: auto; padding: 8px; }
    .tree-group {
      margin-bottom: 6px;
      border-radius: 8px;
      background: rgba(255, 255, 255, 0.02);
      border: 1px solid rgba(255, 255, 255, 0.04);
      overflow: hidden;
    }
    .tree-group-header {
      padding: 10px 12px;
      display: flex;
      align-items: center;
      justify-content: space-between;
      cursor: pointer;
      user-select: none;
    }
    .tree-group-header:hover { background: rgba(255, 255, 255, 0.04); }
    .group-left { display: flex; align-items: center; gap: 6px; font-size: 13px; font-weight: 700; color: #e2e8f0; }
    .group-arrow { width: 14px; height: 14px; transition: transform 0.2s; fill: var(--text-muted); }
    .tree-group.collapsed .group-arrow { transform: rotate(-90deg); }
    .tree-group.collapsed .tree-list { display: none; }
    .group-badge { font-size: 11px; padding: 1px 6px; border-radius: 999px; background: rgba(255, 255, 255, 0.1); color: #cbd5e1; }
    .tree-list { padding: 4px 6px 8px 6px; display: flex; flex-direction: column; gap: 2px; }
    .channel-item {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 8px 10px;
      border-radius: 6px;
      cursor: pointer;
      gap: 8px;
    }
    .channel-item:hover { background: rgba(255, 255, 255, 0.06); }
    .channel-item.active { background: rgba(56, 189, 248, 0.18); border-left: 3px solid var(--accent); }
    .channel-left { display: flex; align-items: center; gap: 8px; overflow: hidden; flex: 1; }
    .channel-icon {
      width: 22px;
      height: 22px;
      border-radius: 4px;
      background: rgba(56, 189, 248, 0.15);
      color: var(--accent);
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 10px;
      font-weight: bold;
      flex-shrink: 0;
    }
    .channel-name { font-size: 13px; color: #f1f5f9; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .channel-item.active .channel-name { color: var(--accent); font-weight: 600; }
    .live-dot { width: 6px; height: 6px; border-radius: 50%; background: #10b981; box-shadow: 0 0 5px #10b981; flex-shrink: 0; }
    .player-area {
      flex: 1;
      display: flex;
      flex-direction: column;
      background: #000;
      min-height: 0;
      position: relative;
      overflow: hidden;
    }
    .video-container {
      flex: 1;
      display: flex;
      align-items: center;
      justify-content: center;
      background: #000;
      position: relative;
      min-height: 0;
      width: 100%;
      height: 100%;
      overflow: hidden;
    }
    video {
      width: 100%;
      height: 100%;
      max-width: 100%;
      max-height: 100%;
      object-fit: contain;
      background: #000;
      outline: none;
    }
    .loading-tip {
      position: absolute;
      color: #38bdf8;
      font-size: 13px;
      background: rgba(15, 23, 42, 0.95);
      border: 1px solid var(--border-color);
      padding: 14px 22px;
      border-radius: 12px;
      cursor: pointer;
      z-index: 10;
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 8px;
      text-align: center;
      max-width: 85%;
      box-shadow: 0 10px 25px rgba(0,0,0,0.5);
    }
    .spinner {
      width: 16px;
      height: 16px;
      border: 2px solid rgba(56, 189, 248, 0.3);
      border-top-color: var(--accent);
      border-radius: 50%;
      animation: spin 0.8s linear infinite;
    }
    @keyframes spin { to { transform: rotate(360deg); } }
    .relay-banner {
      position: absolute;
      top: 18px;
      left: 50%;
      transform: translateX(-50%);
      background: rgba(14, 165, 233, 0.94);
      color: #fff;
      padding: 8px 20px;
      border-radius: 20px;
      font-size: 13px;
      font-weight: 600;
      display: flex;
      align-items: center;
      gap: 8px;
      box-shadow: 0 4px 20px rgba(0,0,0,0.5);
      z-index: 30;
      backdrop-filter: blur(8px);
      letter-spacing: 0.5px;
      pointer-events: none;
      animation: bannerSlideDown 0.3s cubic-bezier(0.16, 1, 0.3, 1);
    }
    @keyframes bannerSlideDown {
      from { opacity: 0; transform: translate(-50%, -15px); }
      to { opacity: 1; transform: translate(-50%, 0); }
    }
    .bottom-bar {
      padding: 10px 16px;
      background: var(--bg-sidebar);
      border-top: 1px solid var(--border-color);
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-shrink: 0;
      flex-wrap: wrap;
      gap: 10px;
      z-index: 20;
    }
    .now-playing { display: flex; align-items: center; gap: 8px; font-size: 13px; }
    .channel-title { font-weight: 700; color: #fff; }
    .tag-engine { font-size: 10px; padding: 2px 6px; border-radius: 4px; background: rgba(255, 255, 255, 0.1); color: #94a3b8; }
    .controls-right { display: flex; align-items: center; gap: 8px; }
    .btn-tool {
      background: rgba(255, 255, 255, 0.08);
      color: #e2e8f0;
      border: 1px solid var(--border-color);
      padding: 6px 12px;
      border-radius: 6px;
      font-size: 12px;
      cursor: pointer;
      transition: background 0.15s;
    }
    .btn-tool:hover { background: rgba(255, 255, 255, 0.18); color: #fff; }
    .btn-fix { background: rgba(56, 189, 248, 0.15); border-color: rgba(56, 189, 248, 0.3); color: var(--accent); }
    .drawer-backdrop {
      display: none;
      position: fixed;
      top: 54px;
      left: 0;
      right: 0;
      bottom: 0;
      background: rgba(0, 0, 0, 0.6);
      z-index: 35;
    }
    @media (max-width: 860px) {
      .btn-toggle-menu { display: flex; }
      .sidebar {
        position: fixed;
        top: 54px;
        bottom: 0;
        left: 0;
        width: 80%;
        max-width: 320px;
        transform: translateX(-100%);
      }
      .sidebar.open { transform: translateX(0); }
      .drawer-backdrop.show { display: block; }
    }
  </style>
</head>
<body>
  <header class="navbar">
    <div class="nav-left">
      <button class="btn-toggle-menu" onclick="toggleSidebar()">☰</button>
      <div class="brand">
        <span class="brand-badge">LIVE</span>
        <span>影音流媒体中心</span>
      </div>
    </div>
    <div class="nav-right" style="display:flex;align-items:center;gap:8px;">
      <button class="btn-tool" onclick="openSubModal()" style="font-size:11px;padding:4px 9px;background:rgba(56,189,248,0.15);color:var(--accent);border-color:rgba(56,189,248,0.3);font-weight:600;">📥 导出订阅</button>
      <span class="stat-badge" id="netIndicator" onclick="openDiagModal()" style="display:none;background:rgba(16,185,129,0.12);color:#10b981;border-color:rgba(16,185,129,0.3);font-size:11px;cursor:pointer;" title="点击打开网络测速与节点诊断">📶 检测中...</span>
      <span class="stat-badge" id="bufferIndicator">缓冲池准备中...</span>
    </div>
  </header>

  <main class="main-layout">
    <div class="drawer-backdrop" id="backdrop" onclick="closeSidebar()"></div>

    <aside class="sidebar" id="sidebar">
      <div class="sidebar-header">
        <input type="text" class="search-input" id="searchBox" placeholder="搜索频道..." oninput="handleSearch(this.value)">
        <div class="sidebar-actions">
          <span id="summaryText">加载中...</span>
          <div>
            <button class="btn-text" onclick="toggleAll(false)">折叠</button>
            <button class="btn-text" onclick="toggleAll(true)">展开</button>
            <button class="btn-text" onclick="loadChannels(true)">刷新</button>
          </div>
        </div>
      </div>
      <div class="tree-container" id="treeContainer"></div>
    </aside>

    <section class="player-area">
      <div class="video-container">
        <div id="relayBanner" class="relay-banner" style="display:none;">
          <span style="font-size:15px;">⚡</span>
          <span id="relayBannerText">后台拉流已经开始执行</span>
        </div>
        <div class="loading-tip" id="loadingTip">
          <div class="spinner" id="loadingSpinner"></div>
          <span id="loadingTipText">正在连接视频流...</span>
        </div>
        <video id="videoElement" controls autoplay playsinline webkit-playsinline x5-playsinline></video>
      </div>

      <div class="bottom-bar">
        <div class="now-playing">
          <span class="live-dot"></span>
          <span class="channel-title" id="activeTitle">未选择频道</span>
          <span class="tag-engine" id="engineTag">Auto</span>
        </div>
        <div class="controls-right">
          <button class="btn-tool btn-fix" onclick="fixAudioVideoSync()">🔄 画面修复</button>
          <button class="btn-tool" onclick="switchRelative(-1)">⏮ 上一频道</button>
          <button class="btn-tool" onclick="switchRelative(1)">⏭ 下一频道</button>
          <button class="btn-tool" onclick="copyStreamUrl()">📋 复制串流</button>
          <button class="btn-tool" onclick="openSubModal()" style="background:rgba(56,189,248,0.18);border-color:rgba(56,189,248,0.3);color:var(--accent);font-weight:600;">📥 订阅源与导出</button>
        </div>
      </div>
    </section>
  </main>

  <script>
    let channelGroups = [];
    let currentChannel = null;
    let flatChannels = [];
    let hlsPlayer = null;
    let mpegtsPlayer = null;
    let syncCheckTimer = null;
    const authPwd = "${authPassword}";

    const video = document.getElementById('videoElement');
    const loadingTip = document.getElementById('loadingTip');
    const loadingTipText = document.getElementById('loadingTipText');
    const loadingSpinner = document.getElementById('loadingSpinner');
    const bufferIndicator = document.getElementById('bufferIndicator');
    const activeTitle = document.getElementById('activeTitle');
    const engineTag = document.getElementById('engineTag');
    const treeContainer = document.getElementById('treeContainer');
    const sidebar = document.getElementById('sidebar');
    const backdrop = document.getElementById('backdrop');

    async function loadChannels(forceRefresh = false) {
      document.getElementById('summaryText').innerText = "加载中...";
      try {
        const res = await fetch('/api/channels?pwd=' + encodeURIComponent(authPwd) + (forceRefresh ? '&refresh=1' : ''));
        const data = await res.json();
        if (data && data.groups) {
          channelGroups = data.groups;
          flattenChannels();
          renderTree();
          if (!currentChannel && flatChannels.length > 0) {
            playChannel(flatChannels[0]);
          }
        }
      } catch (e) {
        document.getElementById('summaryText').innerText = "加载失败";
      }
    }

    function flattenChannels() {
      flatChannels = [];
      let total = 0;
      channelGroups.forEach(g => {
        total += (g.channels ? g.channels.length : 0);
        if (g.channels) {
          g.channels.forEach(ch => {
            flatChannels.push({ ...ch, groupName: g.name });
          });
        }
      });
      document.getElementById('summaryText').innerText = \`共 \${total} 个可用频道\`;
    }

    function renderTree(filter = '') {
      treeContainer.innerHTML = '';
      const kw = filter.trim().toLowerCase();

      channelGroups.forEach((group, gIdx) => {
        const chList = (group.channels || []).filter(c => !kw || c.name.toLowerCase().includes(kw));
        if (kw && chList.length === 0) return;

        const groupDiv = document.createElement('div');
        groupDiv.className = 'tree-group';

        const header = document.createElement('div');
        header.className = 'tree-group-header';
        header.onclick = () => groupDiv.classList.toggle('collapsed');

        const leftSpan = document.createElement('div');
        leftSpan.className = 'group-left';
        leftSpan.innerHTML = \`
          <svg class="group-arrow" viewBox="0 0 24 24"><path d="M7.41 8.59L12 13.17l4.59-4.58L18 10l-6 6-6-6 1.41-1.41z"/></svg>
          <span>\${group.name}</span>
        \`;

        const badge = document.createElement('span');
        badge.className = 'group-badge';
        badge.innerText = chList.length;

        header.appendChild(leftSpan);
        header.appendChild(badge);
        groupDiv.appendChild(header);

        const listDiv = document.createElement('div');
        listDiv.className = 'tree-list';

        chList.forEach(ch => {
          const item = document.createElement('div');
          item.className = 'channel-item' + (currentChannel && currentChannel.url === ch.url ? ' active' : '');
          item.onclick = (e) => {
            e.stopPropagation();
            playChannel({ ...ch, groupName: group.name });
            if (window.innerWidth <= 860) closeSidebar();
          };

          const cLeft = document.createElement('div');
          cLeft.className = 'channel-left';

          const icon = document.createElement('div');
          icon.className = 'channel-icon';
          icon.innerText = 'TV';

          const nameSpan = document.createElement('span');
          nameSpan.className = 'channel-name';
          nameSpan.innerText = ch.name;
          nameSpan.title = ch.name;

          cLeft.appendChild(icon);
          cLeft.appendChild(nameSpan);

          const dot = document.createElement('span');
          dot.className = 'live-dot';

          item.appendChild(cLeft);
          item.appendChild(dot);
          listDiv.appendChild(item);
        });

        groupDiv.appendChild(listDiv);
        treeContainer.appendChild(groupDiv);
      });
    }

    function toggleAll(expand) {
      document.querySelectorAll('.tree-group').forEach(el => {
        if (expand) el.classList.remove('collapsed');
        else el.classList.add('collapsed');
      });
    }

    function handleSearch(val) {
      renderTree(val);
      if (val) toggleAll(true);
    }

    function toggleSidebar() {
      sidebar.classList.toggle('open');
      backdrop.classList.toggle('show');
    }
    function closeSidebar() {
      sidebar.classList.remove('open');
      backdrop.classList.remove('show');
    }

    function hideLoadingAndBanner() {
      loadingTip.style.display = 'none';
      const rb = document.getElementById('relayBanner');
      if (rb) rb.style.display = 'none';
    }

    function playChannel(channel) {
      currentChannel = channel;
      activeTitle.innerText = '[' + channel.groupName + '] ' + channel.name;

      document.querySelectorAll('.channel-item').forEach(el => {
        el.classList.remove('active');
        if (el.innerText.includes(channel.name)) el.classList.add('active');
      });

      destroyPlayers();

      const isDeep = Boolean(channel.isDeepBuffer || (channel.name && channel.name.includes("深度时移蓄水")));
      const relayBanner = document.getElementById('relayBanner');
      const relayBannerText = document.getElementById('relayBannerText');

      if (isDeep) {
        if (relayBanner) {
          relayBannerText.innerText = "⚡ 深度时移蓄水模式已激活（平滑抗抖动）";
          relayBanner.style.display = 'flex';
          clearTimeout(window.__bannerTimer);
          window.__bannerTimer = setTimeout(() => {
            if (relayBanner) relayBanner.style.display = 'none';
          }, 8000);
        }
        loadingTipText.innerHTML = "正在连接: " + channel.name + "...<br><span style='font-size:12px;color:#38bdf8;margin-top:6px;display:block;' id='prebufferProg'>⚡ 正在蓄水缓冲安全池 (0.0s / 8.0s)...</span>";
      } else {
        if (relayBanner) relayBanner.style.display = 'none';
        loadingTipText.innerText = '正在连接: ' + channel.name + '...';
      }

      loadingTip.style.display = 'flex';
      loadingSpinner.style.display = 'block';
      bufferIndicator.innerText = isDeep ? "深度蓄水中 (0.0s)..." : "蓄水缓冲中...";

      const proxyUrl = window.location.origin + '/stream?url=' + encodeURIComponent(channel.url) + '&pwd=' + authPwd;
      const isM3U8 = channel.url.includes('.m3u8') || channel.url.includes('manifest');

      if (isM3U8) {
        engineTag.innerText = "HLS 引擎";
        startHlsStream(proxyUrl);
      } else {
        engineTag.innerText = isDeep ? "MPEG-TS 深度蓄水" : "MPEG-TS 大缓冲";
        startMpegTsStream(proxyUrl, isDeep);
      }

      startSyncWatcher();
    }

    function startHlsStream(url) {
      if (typeof Hls !== 'undefined' && Hls.isSupported()) {
        hlsPlayer = new Hls({
          enableWorker: true,
          lowLatencyMode: false,
          liveSyncDurationCount: 3,
          liveMaxLatencyDurationCount: 8,
          backBufferLength: 30,
          maxBufferLength: 60,
          maxMaxBufferLength: 120,
          maxBufferSize: 60 * 1024 * 1024,
          startFragPrefetch: true,
          fragLoadingTimeOut: 20000,
          fragLoadingMaxRetry: 6,
          fragLoadingRetryDelay: 500,
          manifestLoadingTimeOut: 10000,
          manifestLoadingMaxRetry: 4
        });
        hlsPlayer.loadSource(url);
        hlsPlayer.attachMedia(video);

        let hasStartedPlay = false;
        hlsPlayer.on(Hls.Events.FRAG_BUFFERED, () => {
          if (!hasStartedPlay) {
            hasStartedPlay = true;
            video.play().then(() => {
              hideLoadingAndBanner();
              bufferIndicator.innerText = "播放中 (深度缓冲)";
            }).catch(e => showPlayButton());
          }
        });

        hlsPlayer.on(Hls.Events.MANIFEST_PARSED, () => {
          bufferIndicator.innerText = "预载视频流分片...";
          setTimeout(() => {
            if (!hasStartedPlay) {
              hasStartedPlay = true;
              video.play().then(() => {
                hideLoadingAndBanner();
              }).catch(e => showPlayButton());
            }
          }, 3000);
        });

        let hlsRetryCount = 0;
        hlsPlayer.on(Hls.Events.ERROR, (event, data) => {
          if (data.fatal) {
            hlsRetryCount++;
            if (data.type === Hls.ErrorTypes.NETWORK_ERROR && hlsRetryCount <= 2) {
              bufferIndicator.innerText = '网络重连 (' + hlsRetryCount + '/2)...';
              hlsPlayer.startLoad();
            } else if (data.type === Hls.ErrorTypes.MEDIA_ERROR && hlsRetryCount <= 2) {
              bufferIndicator.innerText = "媒体修复中...";
              hlsPlayer.recoverMediaError();
            } else {
              bufferIndicator.innerText = "切换引擎...";
              destroyPlayers();
              startMpegTsStream(url, false);
            }
          }
        });
      } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
        video.src = url;
        video.play().then(() => {
          hideLoadingAndBanner();
        }).catch(e => showPlayButton());
      } else {
        startMpegTsStream(url, false);
      }
    }

    function startMpegTsStream(url, isDeep = false) {
      if (typeof mpegts !== 'undefined' && mpegts.getFeatureList().mseLivePlayback) {
        const targetPrebuffer = isDeep ? 8.0 : 2.0;

        mpegtsPlayer = mpegts.createPlayer({
          type: 'mpegts',
          isLive: true,
          url: url
        }, {
          enableWorker: false,
          lazyLoad: false,
          lazyLoadMaxDuration: 180,
          enableStashBuffer: true,
          stashInitialSize: isDeep ? 8 * 1024 * 1024 : 3 * 1024 * 1024,
          liveBufferLatencyChasing: false,     // 彻底关闭追赶延迟，杜绝主动丢弃缓存
          liveBufferLatencyMaxLatency: 240,    // 允许最大蓄水 4 分钟
          liveBufferLatencyMinRemain: isDeep ? 25 : 10,
          maxBufferLength: 240,
          autoCleanupSourceBuffer: true,
          autoCleanupMaxBackwardDuration: 60,
          autoCleanupMinBackwardDuration: 30,
          fixAudioTimestampGap: true
        });

        mpegtsPlayer.attachMediaElement(video);
        mpegtsPlayer.load();

        // 深度蓄水监控：先蓄满目标秒数再开播，确保平滑抗卡顿
        let hasStartedPlay = false;
        let prebufferTimer = setInterval(() => {
          if (!mpegtsPlayer) {
            clearInterval(prebufferTimer);
            return;
          }
          if (video.buffered && video.buffered.length > 0) {
            const bufEnd = video.buffered.end(video.buffered.length - 1);
            const bufStart = video.buffered.start(0);
            const bufLen = Math.max(0, bufEnd - bufStart);

            const progEl = document.getElementById('prebufferProg');
            if (progEl) {
              progEl.innerText = '⚡ 正在蓄水缓冲安全池 (' + bufLen.toFixed(1) + 's / ' + targetPrebuffer.toFixed(1) + 's)...';
            }
            bufferIndicator.innerText = '蓄水中: ' + bufLen.toFixed(1) + 's / ' + targetPrebuffer.toFixed(1) + 's';

            if (bufLen >= targetPrebuffer && !hasStartedPlay) {
              hasStartedPlay = true;
              clearInterval(prebufferTimer);
              prebufferTimer = null;
              video.play().then(() => {
                hideLoadingAndBanner();
                bufferIndicator.innerText = '深度蓄水播放中 (' + bufLen.toFixed(1) + 's安全池)';
              }).catch(err => showPlayButton());
            }
          }
        }, 200);
        window.__prebufferTimer = prebufferTimer;

        // 兜底超时：避免源较慢时无限等待，超时即自动开播
        setTimeout(() => {
          if (!hasStartedPlay && mpegtsPlayer) {
            hasStartedPlay = true;
            if (window.__prebufferTimer) {
              clearInterval(window.__prebufferTimer);
              window.__prebufferTimer = null;
            }
            video.play().then(() => {
              hideLoadingAndBanner();
            }).catch(err => showPlayButton());
          }
        }, isDeep ? 9000 : 3500);

        let tsRetryCount = 0;
        mpegtsPlayer.on(mpegts.Events.ERROR, (type, details) => {
          tsRetryCount++;
          if (tsRetryCount <= 2) {
            bufferIndicator.innerText = '重连中 (' + tsRetryCount + '/2)...';
            setTimeout(() => {
              try {
                if (mpegtsPlayer) {
                  mpegtsPlayer.unload();
                  mpegtsPlayer.load();
                  video.play().catch(e => {});
                }
              } catch(e) {}
            }, 2500);
          } else {
            bufferIndicator.innerText = "播放异常";
            loadingTip.style.display = 'flex';
            loadingSpinner.style.display = 'none';
            loadingTipText.innerHTML = "⚠️ 串流连接中断或源站响应异常<br><span style='font-size:12px;color:#94a3b8;margin-top:4px;'>可点击右下角 <b>【📋 复制串流】</b> 粘贴到 <b>PotPlayer/VLC</b> 中尝试播放</span>";
          }
        });
      } else {
        video.src = url;
        video.play().then(() => {
          hideLoadingAndBanner();
        }).catch(e => showPlayButton());
      }
    }

    function fixAudioVideoSync() {
      if (!video) return;
      if (video.buffered && video.buffered.length > 0) {
        const bufEnd = video.buffered.end(video.buffered.length - 1);
        video.currentTime = Math.max(0, bufEnd - 1.5);
      }
      video.play().catch(e => {});
      hideLoadingAndBanner();
    }

    function startSyncWatcher() {
      if (syncCheckTimer) clearInterval(syncCheckTimer);
      let checks = 0;
      syncCheckTimer = setInterval(() => {
        checks++;
        // 播放5秒后若存在缓冲却无画面输出（常见于某些源音视频时间戳严重脱节），自动微调一次
        if (checks === 6 && video.currentTime > 2 && video.videoWidth === 0 && video.buffered && video.buffered.length > 0) {
          fixAudioVideoSync();
        }
        if (video.videoWidth > 0 || checks > 8) {
          clearInterval(syncCheckTimer);
        }
      }, 1000);
    }

    function showPlayButton() {
      loadingTip.style.display = 'flex';
      loadingSpinner.style.display = 'none';
      loadingTipText.innerText = "▶ 轻触此处开始播放";
      loadingTip.onclick = () => {
        video.play();
        hideLoadingAndBanner();
      };
    }

    function destroyPlayers() {
      if (window.__prebufferTimer) {
        clearInterval(window.__prebufferTimer);
        window.__prebufferTimer = null;
      }
      if (syncCheckTimer) {
        clearInterval(syncCheckTimer);
        syncCheckTimer = null;
      }
      if (hlsPlayer) {
        try { hlsPlayer.destroy(); } catch(e) {}
        hlsPlayer = null;
      }
      if (mpegtsPlayer) {
        try {
          mpegtsPlayer.pause();
          mpegtsPlayer.unload();
          mpegtsPlayer.detachMediaElement();
          mpegtsPlayer.destroy();
        } catch(e) {}
        mpegtsPlayer = null;
      }
      video.removeAttribute('src');
      video.load();
    }

    setInterval(() => {
      if (video.buffered && video.buffered.length > 0) {
        const current = video.currentTime;
        const end = video.buffered.end(video.buffered.length - 1);
        const remaining = Math.max(0, end - current).toFixed(1);
        const isDeep = Boolean(currentChannel && (currentChannel.isDeepBuffer || (currentChannel.name && currentChannel.name.includes("深度时移蓄水"))));
        bufferIndicator.innerText = isDeep
          ? ('已蓄水缓冲: ' + remaining + ' 秒 (防卡顿保护中)')
          : ('已蓄水缓冲: ' + remaining + ' 秒');
        if (remaining > 2 && video.videoWidth > 0) {
          hideLoadingAndBanner();
        }
      }
    }, 800);

    function switchRelative(offset) {
      if (!currentChannel || flatChannels.length === 0) return;
      const idx = flatChannels.findIndex(c => c.url === currentChannel.url);
      if (idx === -1) return;
      let nextIdx = idx + offset;
      if (nextIdx < 0) nextIdx = flatChannels.length - 1;
      if (nextIdx >= flatChannels.length) nextIdx = 0;
      playChannel(flatChannels[nextIdx]);
    }

    function copyStreamUrl() {
      if (!currentChannel) return alert("请先选择频道！");
      const streamUrl = currentChannel.url;
      navigator.clipboard.writeText(streamUrl).then(() => {
        alert("已复制原始直连串流地址：\\n" + streamUrl + "\\n\\n请直接粘贴到 PotPlayer 或 VLC 打开即可！");
      }).catch(err => {
        prompt("请复制以下串流地址：", streamUrl);
      });
    }

    let lastNetworkInfo = null;

    function openDiagModal() {
      const modal = document.getElementById('diagModal');
      if (modal) modal.style.display = 'flex';
      refreshDiagStats();
    }

    function closeDiagModal() {
      const modal = document.getElementById('diagModal');
      if (modal) modal.style.display = 'none';
    }

    async function refreshDiagStats() {
      const dIsp = document.getElementById('diagIsp');
      const dLoc = document.getElementById('diagLocation');
      const dColo = document.getElementById('diagColo');
      const dPing = document.getElementById('diagPing');
      const dConclusion = document.getElementById('diagConclusion');

      if (!lastNetworkInfo) {
        try {
          const res = await fetch('/api/network-info');
          lastNetworkInfo = await res.json();
        } catch(e) {}
      }

      if (lastNetworkInfo) {
        dIsp.innerText = (lastNetworkInfo.isp || '未知') + ' (IP: ' + (lastNetworkInfo.ip || '') + ')';
        dLoc.innerText = (lastNetworkInfo.region || '') + ' ' + (lastNetworkInfo.city || '');
        
        const coloMap = {
          'HKG': '中国香港 (HKG - 亚太优质节点)',
          'SJC': '美国圣何塞 (SJC - 晚高峰高延迟跨洋机房)',
          'LAX': '美国洛杉矶 (LAX - 跨洋机房)',
          'NRT': '日本东京 (NRT)',
          'KIX': '日本大阪 (KIX)',
          'SIN': '新加坡 (SIN)',
          'TPE': '中国台北 (TPE)',
          'LHR': '英国伦敦 (LHR)',
          'FRA': '德国法兰克福 (FRA)'
        };
        const coloDesc = coloMap[lastNetworkInfo.colo] || (lastNetworkInfo.colo + ' 机房');
        dColo.innerText = coloDesc;
      }

      dPing.innerText = '正在测试 Ping 延迟...';
      const pings = [];
      for (let i = 0; i < 4; i++) {
        const t0 = performance.now();
        try {
          await fetch('/api/network-info?t=' + Math.random(), { cache: 'no-store' });
          pings.push(Math.round(performance.now() - t0));
        } catch(e) {}
      }
      if (pings.length > 0) {
        const avg = Math.round(pings.reduce((a,b)=>a+b, 0) / pings.length);
        const min = Math.min(...pings);
        const max = Math.max(...pings);
        const color = avg < 100 ? '#10b981' : (avg < 200 ? '#f59e0b' : '#ef4444');
        dPing.innerHTML = '<span style="color:' + color + ';font-weight:bold;">' + avg + ' ms</span> (最小 ' + min + 'ms / 最大 ' + max + 'ms)';

        if (avg > 200 || (lastNetworkInfo && ['SJC', 'LAX', 'SEA', 'PDX'].includes(lastNetworkInfo.colo))) {
          dConclusion.innerHTML = '⚠️ <b>诊断分析：跨洋机房链路高延迟与丢包风险</b><br>当前连接的是 <b>' + (lastNetworkInfo ? lastNetworkInfo.colo : '美西') + '</b> 跨洋机房，延迟约 <b>' + avg + 'ms</b>。<br><b>重要提示：</b>切勿使用“Cloudflare 优选 IP”！优选 IP 在国内晚高峰常遭遇大比例丢包和 TCP 阻断，比默认线路更加卡顿。若感觉播放卡顿，推荐点击右上角<b>【📥 导出订阅】</b>使用 PotPlayer/APTV 配合本地代理秒开播放。';
          dConclusion.style.background = 'rgba(239,68,68,0.15)';
          dConclusion.style.color = '#fca5a5';
        } else {
          dConclusion.innerHTML = '✅ <b>诊断分析：边缘节点延迟良好！</b><br>当前延迟 <b>' + avg + 'ms</b>。如在晚高峰感到视频流频繁缓冲，是由于跨境 TCP 丢包或上游源站波动。推荐点击右上角<b>【📥 导出订阅】</b>将频道源导入独立播放器。';
          dConclusion.style.background = 'rgba(16,185,129,0.15)';
          dConclusion.style.color = '#6ee7b7';
        }
      } else {
        dPing.innerText = '测试失败';
      }
    }

    async function runDiagSpeedTest() {
      const btn = document.getElementById('btnStartSpeedTest');
      const dSpeed = document.getElementById('diagSpeed');
      btn.disabled = true;
      btn.innerText = '正在测速中 (下载 2MB 数据)...';
      dSpeed.innerText = '测试中...';

      const t0 = performance.now();
      try {
        const res = await fetch('/api/speedtest-chunk?size=2&t=' + Math.random(), { cache: 'no-store' });
        const buf = await res.arrayBuffer();
        const durationSec = (performance.now() - t0) / 1000;
        const sizeMb = (buf.byteLength * 8) / (1024 * 1024);
        const mbps = (sizeMb / durationSec).toFixed(2);
        const color = mbps > 10 ? '#10b981' : (mbps > 3 ? '#f59e0b' : '#ef4444');
        dSpeed.innerHTML = '<span style="color:' + color + ';font-weight:bold;">' + mbps + ' Mbps</span> (' + (buf.byteLength/1024/1024).toFixed(1) + 'MB 用时 ' + durationSec.toFixed(2) + 's)';
      } catch(e) {
        dSpeed.innerText = '测速失败: ' + e.message;
      }
      btn.disabled = false;
      btn.innerText = '⚡ 重新执行下载测速';
    }

    function loadNetworkInfo() {
      fetch('/api/network-info')
        .then(r => r.json())
        .then(d => {
          lastNetworkInfo = d;
          const el = document.getElementById('netIndicator');
          if (el && d.colo) {
            let ispLabel = d.isp || '';
            if (ispLabel.includes('Telecom')) ispLabel = '电信';
            else if (ispLabel.includes('Mobile')) ispLabel = '移动';
            else if (ispLabel.includes('Unicom')) ispLabel = '联通';
            el.innerText = '📶 ' + (ispLabel ? ispLabel + ' · ' : '') + d.colo;
            el.title = '点击测速 | 访客IP: ' + d.ip + ' | 运营商: ' + d.isp + ' | 地区: ' + d.region + ' ' + d.city + ' | 接入机房: ' + d.colo;
            el.style.display = 'inline-flex';
          }
        })
        .catch(() => {});
    }

    function openSubModal() {
      const modal = document.getElementById('subModal');
      const directInput = document.getElementById('directSubInput');
      const proxyInput = document.getElementById('proxySubInput');
      const origin = window.location.origin;
      const directUrl = origin + '/playlist.m3u?pwd=' + authPwd + '&type=direct';
      const proxyUrl = origin + '/playlist.m3u?pwd=' + authPwd + '&type=proxy';

      if (directInput) directInput.value = directUrl;
      if (proxyInput) proxyInput.value = proxyUrl;
      if (modal) modal.style.display = 'flex';
    }

    function closeSubModal() {
      const modal = document.getElementById('subModal');
      if (modal) modal.style.display = 'none';
    }

    function copySubUrl(type) {
      const input = document.getElementById(type === 'direct' ? 'directSubInput' : 'proxySubInput');
      if (!input || !input.value) return;
      navigator.clipboard.writeText(input.value).then(() => {
        alert("已成功复制 M3U 订阅链接！\\n\\n可直接粘贴至 PotPlayer / VLC / APTV / TiviMate 打开。");
      }).catch(err => {
        prompt("请复制以下订阅链接：", input.value);
      });
    }

    function downloadM3U(type) {
      const origin = window.location.origin;
      const url = origin + '/playlist.m3u?pwd=' + authPwd + '&type=' + type;
      window.open(url, '_blank');
    }

    window.addEventListener('DOMContentLoaded', () => {
      loadChannels();
      loadNetworkInfo();
    });
  </script>

  <div class="sub-modal" id="subModal" style="display:none;position:fixed;top:0;left:0;right:0;bottom:0;background:rgba(0,0,0,0.75);z-index:9999;align-items:center;justify-content:center;padding:16px;">
    <div style="background:#1e293b;border:1px solid rgba(255,255,255,0.15);border-radius:14px;max-width:500px;width:100%;padding:22px;color:#f8fafc;font-family:sans-serif;box-shadow:0 25px 50px -12px rgba(0,0,0,0.5);">
      <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:14px;">
        <h3 style="font-size:16px;font-weight:700;display:flex;align-items:center;gap:6px;">📥 M3U 播放列表订阅与导出</h3>
        <button onclick="closeSubModal()" style="background:none;border:none;color:#94a3b8;font-size:24px;line-height:1;cursor:pointer;">&times;</button>
      </div>

      <p style="font-size:13px;color:#94a3b8;margin-bottom:16px;line-height:1.5;">
        将生成的标准 M3U 订阅导入到 <b>PotPlayer、VLC、APTV 或 TiviMate</b>，摆脱浏览器沙箱与 Cloudflare 跨洋限速，畅享丝滑播放体验。
      </p>

      <div style="background:rgba(15,23,42,0.7);border:1px solid rgba(255,255,255,0.08);border-radius:10px;padding:14px;margin-bottom:14px;">
        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;">
          <span style="font-size:13px;font-weight:bold;color:#38bdf8;">⚡ 直连订阅源 (推荐 · 极速)</span>
          <span style="font-size:11px;background:rgba(56,189,248,0.15);color:#38bdf8;padding:2px 6px;border-radius:4px;">配合代理秒开</span>
        </div>
        <p style="font-size:12px;color:#cbd5e1;margin-bottom:8px;">
          提取原始直连串流，不经过 Cloudflare Worker 中继。配合本地网络代理分流，延迟最低、无卡顿。
        </p>
        <div style="display:flex;gap:8px;">
          <input type="text" id="directSubInput" readonly style="flex:1;background:rgba(0,0,0,0.4);border:1px solid rgba(255,255,255,0.15);border-radius:6px;padding:6px 10px;color:#fff;font-size:12px;" />
          <button onclick="copySubUrl('direct')" class="btn-tool" style="background:#0284c7;color:#fff;border:none;flex-shrink:0;">复制链接</button>
          <button onclick="downloadM3U('direct')" class="btn-tool" style="flex-shrink:0;">下载文件</button>
        </div>
      </div>

      <div style="background:rgba(15,23,42,0.7);border:1px solid rgba(255,255,255,0.08);border-radius:10px;padding:14px;margin-bottom:18px;">
        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;">
          <span style="font-size:13px;font-weight:bold;color:#10b981;">🛡️ CF 中继订阅源 (免翻墙)</span>
          <span style="font-size:11px;background:rgba(16,185,129,0.15);color:#10b981;padding:2px 6px;border-radius:4px;">全部走 Worker 反代</span>
        </div>
        <p style="font-size:12px;color:#cbd5e1;margin-bottom:8px;">
          串流全部通过本 Worker 反向代理中继。适合无法开启科学代理的播放设备使用。
        </p>
        <div style="display:flex;gap:8px;">
          <input type="text" id="proxySubInput" readonly style="flex:1;background:rgba(0,0,0,0.4);border:1px solid rgba(255,255,255,0.15);border-radius:6px;padding:6px 10px;color:#fff;font-size:12px;" />
          <button onclick="copySubUrl('proxy')" class="btn-tool" style="background:#059669;color:#fff;border:none;flex-shrink:0;">复制链接</button>
          <button onclick="downloadM3U('proxy')" class="btn-tool" style="flex-shrink:0;">下载文件</button>
        </div>
      </div>

      <div style="text-align:right;">
        <button onclick="closeSubModal()" class="btn-tool" style="padding:8px 20px;">关闭</button>
      </div>
    </div>
  </div>

  <div class="diag-modal" id="diagModal" style="display:none;position:fixed;top:0;left:0;right:0;bottom:0;background:rgba(0,0,0,0.75);z-index:9999;align-items:center;justify-content:center;padding:16px;">
    <div style="background:#1e293b;border:1px solid rgba(255,255,255,0.15);border-radius:12px;max-width:440px;width:100%;padding:20px;color:#f8fafc;font-family:sans-serif;box-shadow:0 20px 25px -5px rgba(0,0,0,0.5);">
      <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:16px;">
        <h3 style="font-size:16px;font-weight:600;display:flex;align-items:center;gap:6px;">📶 实时网络与节点诊断</h3>
        <button onclick="closeDiagModal()" style="background:none;border:none;color:#94a3b8;font-size:24px;line-height:1;cursor:pointer;">&times;</button>
      </div>
      
      <div style="background:rgba(15,23,42,0.6);border-radius:8px;padding:12px;margin-bottom:12px;font-size:13px;line-height:1.8;">
        <div>🌐 <b>访客网络：</b><span id="diagIsp">检测中...</span></div>
        <div>📍 <b>物理地区：</b><span id="diagLocation">检测中...</span></div>
        <div>🏢 <b>接入机房：</b><span id="diagColo" style="font-weight:bold;color:#38bdf8;">检测中...</span></div>
        <div>⏱ <b>延迟 (Ping)：</b><span id="diagPing">检测中...</span></div>
        <div>🚀 <b>实时下载带宽：</b><span id="diagSpeed">等待测速...</span></div>
      </div>

      <div id="diagConclusion" style="font-size:12px;padding:10px;border-radius:6px;background:rgba(56,189,248,0.1);color:#7dd3fc;margin-bottom:16px;line-height:1.5;">
        正在收集当前网络指标...
      </div>

      <div style="display:flex;gap:10px;">
        <button onclick="runDiagSpeedTest()" id="btnStartSpeedTest" style="flex:1;background:#0284c7;color:#fff;border:none;padding:10px;border-radius:6px;font-size:13px;cursor:pointer;font-weight:600;">⚡ 立即执行下载测速</button>
        <button onclick="closeDiagModal()" style="background:rgba(255,255,255,0.1);color:#cbd5e1;border:none;padding:10px 16px;border-radius:6px;font-size:13px;cursor:pointer;">关闭</button>
      </div>
    </div>
  </div>
</body>
</html>`;
}