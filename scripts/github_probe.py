#!/usr/bin/env python3
"""
4-hour IPTV fluency & codec prober for GitHub Actions.
Outputs data/channels_verified.json for the serverless proxy-enabled Android app:
  1. PRIVADO: 4 channels using native continuous MPEG-TS streams (same upstream as HK relay)
  2. 国际精选: Probed unique HEVC channels (only kept if playlist + last 2 TS segments pass >=150KB & ffprobe)
  3. 精选TV: Probed oxax.tv channels (native H.264+AAC, resolved dynamically in-app via proxy)
  4. 附加频道: Probed public M3U streams (deduplicated, TTFB <= 3200ms, speed >= 2.5Mbps, H.264+AAC/MP3)
"""

import asyncio
import base64
import json
import os
import re
import subprocess
import time
import urllib.parse

from aiohttp import ClientSession, ClientTimeout, TCPConnector

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUTPUT_JSON_PATH = os.path.join(ROOT_DIR, "data", "channels_verified.json")

EXTRA_SOURCES = [
    ("iptvjs", "https://raw.githubusercontent.com/iptvjs/iptv/main/adultiptv_chs.m3u"),
    ("cracker", "https://raw.githubusercontent.com/cracker999999/TV/main/Adult.m3u"),
    ("sonu", "https://raw.githubusercontent.com/Sonuiptvnew/Sonuiptvnew/main/tv.adult.m3u"),
    ("cooder", "https://raw.githubusercontent.com/cooderiptv/iptv/main/adult.m3u"),
    ("tom229", "https://raw.githubusercontent.com/tom229/IPTV_m3u/main/Adult.m3u"),
    ("adultiptv", "https://adultiptv.net/chs.m3u"),
    ("svefnz", "https://raw.githubusercontent.com/svefnz/IPTVN/main/Adult.m3u"),
    ("vicjl", "https://raw.githubusercontent.com/vicjl/myIPTV/main/Adult.m3u"),
]

EXISTING_MARKERS = [
    "125.227.210.55",
    "88.212.7.11/live/test_",
    "15.204.105.50:25461",
    "ns1026264.ip-15-204-105.us:25461",
    "glassx42.xyz",
    "edge19.vedge.infomaniak.com",
    "d-m-f.iptv-playoutcenter.de",
    "31.43.191.125",
    "a0bn5xro.rostelekom.xyz",
    "u.vipl.one",
]

PRIVADO_CHANNELS = [
    {
        "name": "松視1台",
        "group": "PRIVADO",
        "logo": "https://raw.githubusercontent.com/atsushi444/iptv/main/logo/sonsee1.png",
        "tvgId": "456834",
        "url": "http://ns1026264.ip-15-204-105.us:25461/G2s9zK2n9m/xDtwVfWM8T/88",
        "rawUrl": "http://ns1026264.ip-15-204-105.us:25461/G2s9zK2n9m/xDtwVfWM8T/88",
        "res": "1280x720",
        "codec": "h264/aac",
    },
    {
        "name": "松視2台",
        "group": "PRIVADO",
        "logo": "https://raw.githubusercontent.com/atsushi444/iptv/main/logo/SonSee2.png",
        "tvgId": "456835",
        "url": "http://ns1026264.ip-15-204-105.us:25461/G2s9zK2n9m/xDtwVfWM8T/89",
        "rawUrl": "http://ns1026264.ip-15-204-105.us:25461/G2s9zK2n9m/xDtwVfWM8T/89",
        "res": "1280x720",
        "codec": "h264/aac",
    },
    {
        "name": "松視3台",
        "group": "PRIVADO",
        "logo": "https://raw.githubusercontent.com/atsushi444/iptv/main/logo/sonsee3.png",
        "tvgId": "456836",
        "url": "http://ns1026264.ip-15-204-105.us:25461/G2s9zK2n9m/xDtwVfWM8T/90",
        "rawUrl": "http://ns1026264.ip-15-204-105.us:25461/G2s9zK2n9m/xDtwVfWM8T/90",
        "res": "1280x720",
        "codec": "h264/aac",
    },
    {
        "name": "香蕉台",
        "group": "PRIVADO",
        "logo": "https://raw.githubusercontent.com/atsushi444/iptv/main/logo/Banana.png",
        "tvgId": "456842",
        "url": "http://ns1026264.ip-15-204-105.us:25461/G2s9zK2n9m/xDtwVfWM8T/117",
        "rawUrl": "http://ns1026264.ip-15-204-105.us:25461/G2s9zK2n9m/xDtwVfWM8T/117",
        "res": "1280x720",
        "codec": "h264/aac",
    },
]

HEVC_CHANNELS = [
    {
        "name": "Desire (国际精选)",
        "group": "国际精选",
        "url": "http://88.212.7.11/live/test_desire_hd_hevc/playlist.m3u8",
        "rawUrl": "http://88.212.7.11/live/test_desire_hd_hevc/playlist.m3u8",
        "isHevc": True,
        "res": "1920x1080",
        "codec": "hevc/aac",
    },
    {
        "name": "Leo HD (国际精选)",
        "group": "国际精选",
        "url": "http://88.212.7.11/live/test_leo_hd_hevc/playlist.m3u8",
        "rawUrl": "http://88.212.7.11/live/test_leo_hd_hevc/playlist.m3u8",
        "isHevc": True,
        "res": "1920x1080",
        "codec": "hevc/aac",
    },
    {
        "name": "Reality Kings (国际精选)",
        "group": "国际精选",
        "url": "http://88.212.7.11/live/test_realitykings_sd_hevc/playlist.m3u8",
        "rawUrl": "http://88.212.7.11/live/test_realitykings_sd_hevc/playlist.m3u8",
        "isHevc": True,
        "res": "1920x1080",
        "codec": "hevc/aac",
    },
]

MIN_SPEED_MBPS = 2.5
MAX_TTFB_MS = 3200.0
MIN_SAMPLE_BYTES = 800 * 1024
SUSTAIN_SECONDS = 7.0

OXAX_LIST_URL = "https://oxax.tv/vz_spi.php"
OXAX_BKS = ["556G3", "556G3D", "556G3DQ", "556G3DQ1", "556G3DQ1V"]
OXAX_MIN_SPEED_MBPS = 1.8
OXAX_MAX_TTFB_MS = 4500.0
OXAX_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"


def parse_m3u(m3u_text: str):
    channels = []
    cur = None
    for raw in m3u_text.splitlines():
        line = raw.strip()
        if not line:
            continue
        if line.startswith("#EXTINF:"):
            comma = line.rfind(",")
            name = line[comma + 1 :].strip() if comma != -1 else "未命名频道"
            attrs = line[:comma] if comma != -1 else line
            grp_m = re.search(r'group-title="([^"]*)"', attrs, re.I)
            logo_m = re.search(r'tvg-logo="([^"]*)"', attrs, re.I)
            tvg_m = re.search(r'tvg-id="([^"]*)"', attrs, re.I)
            cur = {
                "name": name,
                "group": grp_m.group(1) if grp_m else "",
                "logo": logo_m.group(1) if logo_m else "",
                "tvgId": tvg_m.group(1) if tvg_m else "",
            }
        elif not line.startswith("#") and cur is not None:
            cur["url"] = line
            channels.append(cur)
            cur = None
    return channels


def ffprobe_codec(data: bytes, allowed_video=("h264",)):
    if len(data) < 4096:
        return None
    try:
        proc = subprocess.run(
            [
                "ffprobe",
                "-v",
                "error",
                "-show_entries",
                "stream=codec_type,codec_name,width,height",
                "-of",
                "json",
                "-i",
                "pipe:0",
            ],
            input=data[: 2 * 1024 * 1024],
            capture_output=True,
            timeout=5,
        )
        if proc.returncode != 0:
            return None
        info = json.loads(proc.stdout.decode("utf-8", errors="ignore") or "{}")
        streams = info.get("streams", [])
        v = next((s for s in streams if s.get("codec_type") == "video"), None)
        a = next((s for s in streams if s.get("codec_type") == "audio"), None)
        if not v:
            return None
        vcodec = (v.get("codec_name") or "").lower()
        acodec = (a.get("codec_name") or "").lower() if a else ""
        if vcodec not in allowed_video:
            return None
        if acodec and acodec not in ("aac", "mp3"):
            return None
        w = v.get("width") or 0
        h = v.get("height") or 0
        return {
            "vcodec": vcodec,
            "acodec": acodec or "none",
            "res": f"{w}x{h}" if w and h else "",
        }
    except Exception:
        return None


def _canonical_hls_stem(seg_url: str) -> str:
    p = urllib.parse.urlparse(seg_url)
    stem = re.sub(r"[-_]\d+\.(ts|m4s).*$", "", p.path, flags=re.I)
    return f"{p.netloc.lower()}{stem}"


async def probe_channel(session: ClientSession, ch: dict):
    url = ch["url"]
    headers = {"User-Agent": OXAX_UA, "Accept": "*/*"}
    t0 = time.monotonic()
    resp = None
    try:
        resp = await session.get(
            url,
            headers=headers,
            allow_redirects=True,
            timeout=ClientTimeout(total=15, connect=3.5, sock_connect=3.5, sock_read=3.5),
        )
        if resp.status != 200:
            return None

        first_chunk = await resp.content.read(16384)
        t_first = time.monotonic()
        ttfb_ms = (t_first - t0) * 1000.0
        if not first_chunk or ttfb_ms > MAX_TTFB_MS:
            return None

        ctype = (resp.headers.get("Content-Type") or "").lower()
        final_url = str(resp.url)
        is_m3u8 = (
            b"#EXTM3U" in first_chunk[:200]
            or "mpegurl" in ctype
            or ".m3u8" in urllib.parse.urlparse(final_url).path.lower()
        )

        canon = final_url
        if is_m3u8:
            parts = [first_chunk]
            plen = len(first_chunk)
            while plen < 512 * 1024:
                c = await resp.content.read(65536)
                if not c:
                    break
                parts.append(c)
                plen += len(c)
            resp.release()
            resp = None
            m3u_text = b"".join(parts).decode("utf-8", errors="ignore")
            seg_lines = [
                ln.strip()
                for ln in m3u_text.splitlines()
                if ln.strip() and not ln.strip().startswith("#")
            ]
            if "#EXT-X-STREAM-INF" in m3u_text and seg_lines:
                sub_url = urllib.parse.urljoin(final_url, seg_lines[0])
                async with session.get(
                    sub_url,
                    headers=headers,
                    allow_redirects=True,
                    timeout=ClientTimeout(total=10, connect=3.5, sock_read=4.0),
                ) as sub_resp:
                    if sub_resp.status != 200:
                        return None
                    final_url = str(sub_resp.url)
                    m3u_text = (await sub_resp.read()).decode("utf-8", errors="ignore")
                    seg_lines = [
                        ln.strip()
                        for ln in m3u_text.splitlines()
                        if ln.strip() and not ln.strip().startswith("#")
                    ]

            if not seg_lines:
                return None

            canon = _canonical_hls_stem(urllib.parse.urljoin(final_url, seg_lines[-1]))
            sample_segs = seg_lines[-2:] if len(seg_lines) >= 2 else seg_lines[-1:]
            total_seg_bytes = 0
            seg_sample_data = b""
            ts0 = time.monotonic()
            for sline in sample_segs:
                seg_url = urllib.parse.urljoin(final_url, sline)
                async with session.get(
                    seg_url,
                    headers=headers,
                    allow_redirects=True,
                    timeout=ClientTimeout(total=14, connect=3.5, sock_read=5.0),
                ) as sgr:
                    if sgr.status != 200:
                        return None
                    schunks = []
                    sgot = 0
                    while sgot < 4 * 1024 * 1024:
                        c = await sgr.content.read(65536)
                        if not c:
                            break
                        schunks.append(c)
                        sgot += len(c)
                    sdata = b"".join(schunks)
                    total_seg_bytes += len(sdata)
                    if not seg_sample_data:
                        seg_sample_data = sdata
            sdt = max(0.05, time.monotonic() - ts0)
            if total_seg_bytes < 80 * 1024:
                return None
            speed_mbps = (total_seg_bytes * 8.0) / 1e6 / sdt
            codec_info = await asyncio.to_thread(ffprobe_codec, seg_sample_data)
        else:
            sample_buf = bytearray(first_chunk)
            total = len(first_chunk)
            last_data_at = t_first
            while (time.monotonic() - t_first) < SUSTAIN_SECONDS:
                c = await resp.content.read(32768)
                if not c:
                    return None
                now = time.monotonic()
                if now - last_data_at > 2.8:
                    return None
                last_data_at = now
                total += len(c)
                if len(sample_buf) < 1024 * 1024:
                    sample_buf.extend(c[: 1024 * 1024 - len(sample_buf)])

            dt = max(0.1, time.monotonic() - t_first)
            resp.release()
            resp = None

            after_first = total - len(first_chunk)
            if total < MIN_SAMPLE_BYTES or after_first <= 0:
                return None
            speed_mbps = (after_first * 8.0) / 1e6 / dt
            codec_info = await asyncio.to_thread(ffprobe_codec, bytes(sample_buf))

        if not codec_info or speed_mbps < MIN_SPEED_MBPS:
            return None

        score = round(speed_mbps - (ttfb_ms / 1000.0) * 1.2, 2)
        return {
            **ch,
            "rawUrl": ch["url"],
            "canon": canon,
            "isRelay": False,
            "speedMbps": round(speed_mbps, 2),
            "ttfbMs": round(ttfb_ms),
            "res": codec_info["res"],
            "codec": codec_info["vcodec"],
            "score": score,
        }
    except Exception:
        return None
    finally:
        if resp is not None:
            resp.release()


def decode_oxax_entry_url(html: str) -> str | None:
    m_kodk = re.search(r'var\s+kodk\s*=\s*"([^"]+)"', html)
    m_kos = re.search(r'var\s+kos\s*=\s*"([^"]+)"', html)
    m_pstr = re.search(r'new\s+Playerjs\("([^"]+)"\)', html)
    if not (m_kodk and m_kos and m_pstr):
        return None
    kodk, kos, pstr = m_kodk.group(1), m_kos.group(1), m_pstr.group(1)
    if not pstr.startswith("#F"):
        return None
    a = pstr[2:]
    for i in range(4, -1, -1):
        tok = "F" + base64.b64encode(OXAX_BKS[i].encode()).decode()
        a = a.replace(tok, "", 1)
    dec_json = json.loads(base64.b64decode(a).decode("utf-8"))
    url_tmpl = dec_json["file"].split(" or ")[0]
    return url_tmpl.replace("{v1}", kodk).replace("{v2}", kos)


async def probe_oxax_channel(session: ClientSession, title: str, path: str):
    slug = path.strip("/").replace(".html", "")
    headers = {
        "User-Agent": OXAX_UA,
        "Referer": "https://oxax.tv/",
        "Origin": "https://oxax.tv",
        "Accept": "*/*",
    }
    try:
        async with session.get(
            f"https://oxax.tv{path}",
            headers=headers,
            timeout=ClientTimeout(total=10, connect=4, sock_read=6),
        ) as pr:
            if pr.status != 200:
                return None
            html = await pr.text(encoding="utf-8", errors="ignore")

        entry_url = decode_oxax_entry_url(html)
        if not entry_url:
            return None

        t0 = time.monotonic()
        async with session.get(
            entry_url,
            headers=headers,
            allow_redirects=True,
            timeout=ClientTimeout(total=14, connect=5, sock_read=8),
        ) as mr:
            if mr.status != 200:
                return None
            resolved_url = str(mr.url)
            m3u_bytes = await mr.read()
        ttfb_ms = (time.monotonic() - t0) * 1000.0
        if not m3u_bytes or ttfb_ms > OXAX_MAX_TTFB_MS:
            return None

        m3u_text = m3u_bytes.decode("utf-8", errors="ignore")
        seg_lines = [
            ln.strip()
            for ln in m3u_text.splitlines()
            if ln.strip() and not ln.strip().startswith("#")
        ]
        if not seg_lines:
            return None

        sample_segs = seg_lines[-1:]
        total_seg_bytes = 0
        seg_sample_data = b""
        ts0 = time.monotonic()
        for sline in sample_segs:
            seg_url = urllib.parse.urljoin(resolved_url, sline)
            async with session.get(
                seg_url,
                headers=headers,
                allow_redirects=True,
                timeout=ClientTimeout(total=16, connect=5, sock_read=8),
            ) as sgr:
                if sgr.status != 200:
                    return None
                schunks = []
                sgot = 0
                while sgot < 6 * 1024 * 1024:
                    c = await sgr.content.read(65536)
                    if not c:
                        break
                    schunks.append(c)
                    sgot += len(c)
                sdata = b"".join(schunks)
                total_seg_bytes += len(sdata)
                if not seg_sample_data:
                    seg_sample_data = sdata
        sdt = max(0.05, time.monotonic() - ts0)
        if total_seg_bytes < 80 * 1024:
            return None
        speed_mbps = (total_seg_bytes * 8.0) / 1e6 / sdt
        if speed_mbps < OXAX_MIN_SPEED_MBPS:
            return None

        codec_info = await asyncio.to_thread(ffprobe_codec, seg_sample_data)
        if not codec_info or codec_info["vcodec"] != "h264" or codec_info["acodec"] != "aac":
            return None

        score = round(speed_mbps - (ttfb_ms / 1000.0) * 0.6, 2)
        return {
            "name": title,
            "group": "精选TV",
            "slug": slug,
            "oxaxPath": path,
            "url": f"oxax://{slug}",
            "rawUrl": f"https://oxax.tv{path}",
            "logo": "",
            "tvgId": "",
            "isRelay": False,
            "isOxax": True,
            "speedMbps": round(speed_mbps, 2),
            "ttfbMs": round(ttfb_ms),
            "res": codec_info["res"],
            "codec": "h264/aac",
            "score": score,
        }
    except Exception:
        return None


async def probe_oxax_all(session: ClientSession, existing_oxax: list):
    try:
        async with session.get(
            OXAX_LIST_URL,
            headers={"User-Agent": OXAX_UA, "Referer": "https://oxax.tv/"},
            timeout=ClientTimeout(total=12),
        ) as r:
            if r.status != 200:
                return existing_oxax, len(existing_oxax)
            sp = await r.text(encoding="utf-8", errors="ignore")
        raw_items = re.findall(r'<div class="tv_sp" title="([^"]+)"><a href="([^"]+)"', sp)
        if not raw_items:
            return existing_oxax, len(existing_oxax)
        sem = asyncio.Semaphore(2)

        async def _run_ox(title, path):
            async with sem:
                await asyncio.sleep(0.35)
                return await probe_oxax_channel(session, title, path)

        res = await asyncio.gather(*(_run_ox(t, p) for t, p in raw_items))
        passed = sorted(
            [x for x in res if x],
            key=lambda x: (-x.get("score", 0), x.get("ttfbMs", 9999)),
        )
        if len(passed) < 10 and len(existing_oxax) >= 15:
            print(f"Oxax probe returned too few ({len(passed)}), keeping previous {len(existing_oxax)}.")
            return existing_oxax, len(raw_items)
        print(f"Oxax probe complete: scanned={len(raw_items)}, passed={len(passed)}")
        return passed, len(raw_items)
    except Exception as e:
        print(f"Oxax probe error: {e}")
        return existing_oxax, len(existing_oxax)


async def probe_extra_all(session: ClientSession, existing_extra: list):
    dedup = {}
    for _, src_url in EXTRA_SOURCES:
        try:
            async with session.get(
                src_url,
                headers={"User-Agent": "Mozilla/5.0"},
                timeout=ClientTimeout(total=15),
            ) as r:
                if r.status != 200:
                    continue
                txt = await r.text(encoding="utf-8", errors="ignore")
            for item in parse_m3u(txt):
                su = item["url"].strip()
                if any(m in su for m in EXISTING_MARKERS):
                    continue
                if su not in dedup:
                    dedup[su] = {**item, "group": "附加频道"}
        except Exception:
            continue

    if not dedup:
        return existing_extra, len(existing_extra)

    sem = asyncio.Semaphore(20)

    async def _run(ch):
        async with sem:
            return await probe_channel(session, ch)

    res = await asyncio.gather(*(_run(ch) for ch in dedup.values()))
    passed = [r for r in res if r]
    by_canon = {}
    for r in passed:
        canon = r.get("canon") or r["url"]
        prev = by_canon.get(canon)
        if not prev or r["score"] > prev["score"]:
            by_canon[canon] = {**r, "group": "附加频道"}

    ordered = sorted(
        by_canon.values(), key=lambda x: (-x.get("score", 0), x.get("ttfbMs", 9999))
    )
    if len(ordered) < 5 and len(existing_extra) >= 10:
        print(f"Extra probe returned too few ({len(ordered)}), keeping previous {len(existing_extra)}.")
        return existing_extra, len(dedup)
    print(f"Extra probe complete: unique_scanned={len(dedup)}, passed={len(ordered)}")
    return ordered, len(dedup)


async def probe_hevc_channel(session: ClientSession, ch: dict):
    headers = {"User-Agent": OXAX_UA, "Accept": "*/*"}
    try:
        async with session.get(
            ch["url"],
            headers=headers,
            allow_redirects=True,
            timeout=ClientTimeout(total=10, connect=4, sock_read=5),
        ) as mr:
            if mr.status != 200:
                return None
            final_url = str(mr.url)
            m3u_text = (await mr.read()).decode("utf-8", errors="ignore")
        segs = [
            ln.strip()
            for ln in m3u_text.splitlines()
            if ln.strip() and not ln.strip().startswith("#")
        ]
        if len(segs) < 2:
            return None
        total_bytes = 0
        t0 = time.monotonic()
        for sline in segs[-2:]:
            seg_url = urllib.parse.urljoin(final_url, sline)
            async with session.get(
                seg_url,
                headers=headers,
                allow_redirects=True,
                timeout=ClientTimeout(total=12, connect=4, sock_read=6),
            ) as sr:
                if sr.status != 200:
                    return None
                sdata = await sr.read()
            # Guard against 1.3KB corrupt/truncated TS chunks that crash hardware MediaCodec
            if len(sdata) < 150 * 1024:
                return None
            info = await asyncio.to_thread(ffprobe_codec, sdata, ("hevc", "h264"))
            if not info:
                return None
            total_bytes += len(sdata)
        dt = max(0.05, time.monotonic() - t0)
        speed_mbps = (total_bytes * 8.0) / 1e6 / dt
        if speed_mbps < 2.0:
            return None
        return {**ch, "speedMbps": round(speed_mbps, 2)}
    except Exception:
        return None


async def probe_hevc_all(session: ClientSession):
    res = await asyncio.gather(*(probe_hevc_channel(session, ch) for ch in HEVC_CHANNELS))
    passed = [x for x in res if x]
    print(f"HEVC probe complete: passed={len(passed)}/{len(HEVC_CHANNELS)}")
    return passed


async def main():
    existing_oxax, existing_extra = [], []
    if os.path.exists(OUTPUT_JSON_PATH):
        try:
            prev = json.load(open(OUTPUT_JSON_PATH, "r", encoding="utf-8"))
            for ch in prev.get("channels") or []:
                if ch.get("group") == "精选TV":
                    existing_oxax.append(ch)
                elif ch.get("group") == "附加频道":
                    existing_extra.append(ch)
        except Exception:
            pass

    connector = TCPConnector(
        limit=30, limit_per_host=4, ttl_dns_cache=300, enable_cleanup_closed=True, ssl=False
    )
    async with ClientSession(connector=connector) as session:
        hevc_chs = await probe_hevc_all(session)
        oxax_chs, oxax_scanned = await probe_oxax_all(session, existing_oxax)
        extra_chs, extra_scanned = await probe_extra_all(session, existing_extra)

    now_ts = int(time.time())
    now_str = time.strftime("%Y-%m-%d %H:%M:%S UTC", time.gmtime(now_ts))
    channels = PRIVADO_CHANNELS + hevc_chs + oxax_chs + extra_chs
    payload = {
        "channels": channels,
        "count": len(channels),
        "probe_meta": {
            "tested_at": now_ts,
            "tested_at_str": now_str,
            "in_progress": False,
            "total_scanned": extra_scanned,
            "passed_count": len(extra_chs),
            "oxax_total_scanned": oxax_scanned,
            "oxax_passed_count": len(oxax_chs),
            "oxax_tested_at": now_ts,
            "oxax_tested_at_str": now_str,
        },
        "oxax_bks": OXAX_BKS,
    }
    os.makedirs(os.path.dirname(OUTPUT_JSON_PATH), exist_ok=True)
    tmp = OUTPUT_JSON_PATH + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(payload, f, ensure_ascii=False, indent=2)
    os.replace(tmp, OUTPUT_JSON_PATH)
    print(f"Saved {len(channels)} verified channels to {OUTPUT_JSON_PATH}")


if __name__ == "__main__":
    asyncio.run(main())
