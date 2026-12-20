"""Nova live training sync — два канала вместо коммита раз в 5 секунд.

Быстрый канал (5 с, локально, бесплатно):
    * runs/<run_id>/live.json  — атомарная перезапись
    * HTTP: GET /api/live (JSON), GET / (дашборд), GET /api/history
Медленный канал (300 с по умолчанию):
    * один commit в GitHub: runs/<run_id>/live.json + metrics.jsonl

Токен берётся из env GITHUB_TOKEN / GH_TOKEN или из Colab Secret GITHUB_TOKEN.
В коде токена нет и быть не должно.
"""
from __future__ import annotations

import base64
import functools
import json
import os
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import deque
from datetime import UTC, datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

DEFAULT_REPO = "Alexkkkkk/Nova"
DEFAULT_BRANCH = "main"
TOKEN_ENVS = ("GITHUB_TOKEN", "GH_TOKEN", "NOVA_GH_TOKEN")

PAGE = """<!doctype html><html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Nova live</title>
<style>body{margin:0;background:#0d1117;color:#e6edf3;font:14px/1.6 ui-monospace,Menlo,monospace}
header{padding:14px 18px;background:#161b22;border-bottom:1px solid #30363d}
main{padding:18px;max-width:860px}.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:10px}
.card{background:#161b22;border:1px solid #30363d;border-radius:10px;padding:10px}
.k{color:#8b949e;font-size:11px;text-transform:uppercase}.v{font-size:19px}
.bar{height:9px;background:#21262d;border-radius:9px;overflow:hidden;margin:12px 0 6px}
.bar>i{display:block;height:100%;width:0;background:linear-gradient(90deg,#3fb950,#58a6ff)}
.muted{color:#8b949e}</style></head><body>
<header><b id="rid">Nova</b> · <span id="status">…</span></header><main>
<div class="bar"><i id="bar"></i></div><div class="muted" id="prog">—</div>
<div class="grid" style="margin-top:14px">
<div class="card"><div class="k">step</div><div class="v" id="step">—</div></div>
<div class="card"><div class="k">loss</div><div class="v" id="loss">—</div></div>
<div class="card"><div class="k">val</div><div class="v" id="val">—</div></div>
<div class="card"><div class="k">ppl</div><div class="v" id="ppl">—</div></div>
<div class="card"><div class="k">tok/s</div><div class="v" id="tps">—</div></div>
<div class="card"><div class="k">eta</div><div class="v" id="eta">—</div></div></div>
<p class="muted" id="foot">—</p></main><script>
const f=(v,d=3)=>v==null?'—':Number(v).toFixed(d);
async function t(){try{const d=await (await fetch('/api/live',{cache:'no-store'})).json();
rid.textContent=d.run_id;status.textContent=d.status;step.textContent=d.step+'/'+(d.total_steps||'?');
loss.textContent=f(d.loss);val.textContent=f(d.val_loss);ppl.textContent=f(d.perplexity,2);
tps.textContent=f(d.tokens_per_sec,0);eta.textContent=d.eta_sec==null?'—':Math.round(d.eta_sec/60)+' мин';
bar.style.width=(100*(d.progress||0)).toFixed(1)+'%';
prog.textContent=(100*(d.progress||0)).toFixed(1)+'% · '+d.updated_at;
foot.textContent='git: '+(d.git_synced_at||'—')+' / '+d.github_interval+' с · fast: '+d.fast_interval+' с';
}catch(e){status.textContent='offline';}}
setInterval(t,2000);t();</script></body></html>"""


def load_token(explicit: str | None = None) -> str | None:
    if explicit:
        return explicit.strip()
    for name in TOKEN_ENVS:
        if os.environ.get(name):
            return os.environ[name].strip()
    try:  # только в Colab
        from google.colab import userdata  # type: ignore

        value = userdata.get("GITHUB_TOKEN")
        return str(value).strip() if value else None
    except Exception:
        return None


class _Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def __init__(self, *a: Any, sync: LiveSync, **kw: Any) -> None:
        self.sync = sync
        super().__init__(*a, **kw)

    def log_message(self, *_: Any) -> None:
        return

    def _out(self, code: int, body: bytes, ctype: str) -> None:
        self.send_response(code)
        self.send_header("Content-Type", f"{ctype}; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self) -> None:
        path = urllib.parse.urlparse(self.path).path.rstrip("/") or "/"
        if path in ("/api/live", "/live.json"):
            body = json.dumps(self.sync.snapshot(), ensure_ascii=False).encode()
            self._out(200, body, "application/json")
        elif path == "/api/history":
            body = json.dumps(self.sync.snapshot()["history"], ensure_ascii=False).encode()
            self._out(200, body, "application/json")
        elif path == "/api/health":
            self._out(200, b'{"ok":true}', "application/json")
        elif path in ("/", "/index.html"):
            self._out(200, PAGE.encode(), "text/html")
        else:
            self._out(404, b'{"error":"not found"}', "application/json")


class LiveSync:
    FIELDS = ("status", "step", "total_steps", "loss", "val_loss", "perplexity", "lr",
              "tokens", "device", "note")

    def __init__(self, run_id: str | None = None, repo: str = DEFAULT_REPO,
                 branch: str = DEFAULT_BRANCH, interval: float = 5.0,
                 github_interval: float = 300.0, http_port: int = 8000,
                 host: str = "0.0.0.0", out_dir: str | Path = ".", history: int = 300,
                 token: str | None = None, github: bool = True,
                 verbose: bool = True) -> None:
        self.run_id = run_id or datetime.now(UTC).strftime("run-%Y%m%d-%H%M%S")
        self.repo, self.branch = repo, branch
        self.interval = max(1.0, float(interval))
        self.github_interval = max(30.0, float(github_interval))
        self.host, self.port = host, int(http_port)
        self.out_dir, self.verbose = Path(out_dir), verbose
        self._token = load_token(token) if github else None
        self._github = bool(github and self._token)
        self._lock, self._stop = threading.RLock(), threading.Event()
        self._flush_lock = threading.Lock()
        self._threads: list[threading.Thread] = []
        self._history: deque[dict[str, Any]] = deque(maxlen=max(2, history))
        self._server: ThreadingHTTPServer | None = None
        self._shas: dict[str, str] = {}
        self._last_step = -1
        self._quota: int | None = None
        self._git_error = ""
        self.live_path = self.out_dir / "runs" / self.run_id / "live.json"
        self.metrics_path = self.out_dir / "runs" / self.run_id / "metrics.jsonl"
        self._s: dict[str, Any] = {
            "run_id": self.run_id, "status": "starting", "step": 0, "total_steps": 0,
            "loss": None, "val_loss": None, "perplexity": None, "lr": None, "tokens": 0,
            "device": "", "note": "", "started_at": time.time(), "updated_at": time.time(),
            "git_synced_at": None, "git_error": "",
        }

    def _say(self, msg: str) -> None:
        if self.verbose:
            print(f"[sync] {msg}", flush=True)

    def update(self, **fields: Any) -> None:
        with self._lock:
            for key, value in fields.items():
                if key not in self._s:
                    raise AttributeError(f"неизвестное поле live-состояния: {key}")
                self._s[key] = value
            self._s["updated_at"] = time.time()
            if self._s["status"] in ("starting", "idle"):
                self._s["status"] = "training"

    @staticmethod
    def _iso(ts: float | None) -> str | None:
        return datetime.fromtimestamp(ts, UTC).isoformat(timespec="seconds") if ts else None

    def snapshot(self) -> dict[str, Any]:
        with self._lock:
            data = dict(self._s)
            data["history"] = list(self._history)[-120:]
        elapsed = max(1e-9, data["updated_at"] - data["started_at"])
        step, total = data["step"] or 0, data["total_steps"] or 0
        rate = step / elapsed if step else 0.0
        data["progress"] = round(step / total, 4) if total else 0.0
        data["elapsed_sec"] = round(elapsed, 1)
        data["tokens_per_sec"] = round(data["tokens"] / elapsed, 1) if data["tokens"] else 0.0
        data["eta_sec"] = round((total - step) / rate, 1) if rate > 0 and total > step else None
        data["started_at"] = self._iso(data["started_at"])
        data["updated_at"] = self._iso(data["updated_at"])
        data["git_synced_at"] = self._iso(data["git_synced_at"])
        data["github_enabled"] = self._github
        data["github_interval"] = self.github_interval
        data["fast_interval"] = self.interval
        data["repo"], data["branch"], data["source"] = self.repo, self.branch, "nova-live-sync"
        return data

    # быстрый канал -------------------------------------------------------
    def flush(self) -> dict[str, Any]:
        # The fast timer and GitHub push can overlap; serialize replace/append so
        # they do not race on the shared live.json.tmp path.
        with self._flush_lock:
            return self._flush_once()

    def _flush_once(self) -> dict[str, Any]:
        data = self.snapshot()
        self.live_path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.live_path.with_name("live.json.tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
        os.replace(tmp, self.live_path)
        with self._lock:
            if self._s["step"] != self._last_step:
                self._last_step = self._s["step"]
                point = {"t": data["updated_at"], "step": self._s["step"], "loss": data["loss"],
                         "val_loss": data["val_loss"], "perplexity": data["perplexity"],
                         "lr": data["lr"]}
                self._history.append(point)
                with self.metrics_path.open("a", encoding="utf-8") as fh:
                    fh.write(json.dumps(point, ensure_ascii=False) + "\n")
        return data

    def _fast(self) -> None:
        while not self._stop.wait(self.interval):
            try:
                self.flush()
            except Exception as exc:
                self._say(f"fast error: {type(exc).__name__}: {exc}")

    # медленный канал -----------------------------------------------------
    def _headers(self) -> dict[str, str]:
        return {"Authorization": f"Bearer {self._token}",
                "Accept": "application/vnd.github+json",
                "X-GitHub-Api-Version": "2022-11-28",
                "Content-Type": "application/json",
                "User-Agent": "nova-live-sync/1.0"}

    def _quota(self, resp: Any) -> None:
        try:
            left = resp.headers.get("x-ratelimit-remaining")
            if left is not None:
                self._quota = int(left)
        except Exception:
            pass

    def _sha(self, url: str) -> str | None:
        req = urllib.request.Request(f"{url}?ref={urllib.parse.quote(self.branch)}",
                                     headers=self._headers())
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                self._quota(resp)
                return json.loads(resp.read().decode() or "{}").get("sha")
        except urllib.error.HTTPError as exc:
            if exc.code == 404:
                return None
            self._git_error = f"GET HTTP {exc.code}"
        except Exception as exc:
            self._git_error = f"GET {type(exc).__name__}: {exc}"
        return None

    def _put(self, path: str, text: str, message: str) -> bool:
        url = f"https://api.github.com/repos/{self.repo}/contents/{path}"
        sha = self._shas.get(path) or self._sha(url)
        payload: dict[str, Any] = {"message": message, "branch": self.branch,
                                   "content": base64.b64encode(text.encode()).decode()}
        if sha:
            payload["sha"] = sha
        req = urllib.request.Request(url, data=json.dumps(payload).encode(),
                                     method="PUT", headers=self._headers())
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                self._quota(resp)
                body = json.loads(resp.read().decode() or "{}")
            self._shas[path] = (body.get("content") or {}).get("sha", sha or "")
            self._git_error = ""
            return True
        except urllib.error.HTTPError as exc:
            self._git_error = f"PUT HTTP {exc.code}: {exc.read().decode('utf-8', 'replace')[:300]}"
        except Exception as exc:
            self._git_error = f"PUT {type(exc).__name__}: {exc}"
        self._say(f"commit failed for {path}: {self._git_error}")
        return False

    def push(self) -> bool:
        if not self._github:
            return False
        if self._quota is not None and self._quota < 50:
            self._say(f"пропуск коммита: осталось {self._quota} запросов к API в час")
            return False
        with self._lock:
            previous_synced_at = self._s["git_synced_at"]
            sync_started_at = time.time()
            # The timestamp is included in the payload being committed. If the
            # live-file PUT fails, restore the prior known-good value below.
            self._s["git_synced_at"] = sync_started_at
        data = self.snapshot()
        live_ok = self._put(f"runs/{self.run_id}/live.json",
                            json.dumps(data, ensure_ascii=False, indent=2),
                            f"nova: live {self.run_id} step {data['step']} loss {data['loss']}")
        metrics_ok = True
        if live_ok and data["history"]:
            lines = "\n".join(json.dumps(p, ensure_ascii=False) for p in data["history"])
            metrics_ok = self._put(f"runs/{self.run_id}/metrics.jsonl", lines + "\n",
                                   f"nova: metrics {self.run_id} step {data['step']}")
        ok = live_ok and metrics_ok
        with self._lock:
            if live_ok:
                self._s["git_synced_at"] = sync_started_at
                self._s["git_error"] = "" if metrics_ok else self._git_error
                if ok:
                    self._say(f"commit ok @ step {data['step']}")
            else:
                self._s["git_synced_at"] = previous_synced_at
                self._s["git_error"] = self._git_error
        try:
            self.flush()
        except Exception as exc:
            self._say(f"local flush after GitHub push failed: {type(exc).__name__}: {exc}")
        if not ok:
            self._say(f"commit incomplete @ step {data['step']}: {self._git_error or 'metrics push failed'}")
        return ok

    def _slow(self) -> None:
        while not self._stop.wait(self.github_interval):
            try:
                self.push()
            except Exception as exc:
                self._say(f"git error: {type(exc).__name__}: {exc}")

    # сервис --------------------------------------------------------------
    def start(self) -> LiveSync:
        self.flush()
        self._say(f"run {self.run_id} · fast={self.interval:g}s · github={self.github_interval:g}s")
        if self._github:
            self._spawn(self._slow, "github")
        else:
            self._say("канал GitHub выключен: нет токена в env/Colab Secret")
        self._spawn(self._fast, "fast")
        if self.port:
            try:
                server = ThreadingHTTPServer((self.host, self.port),
                                             functools.partial(_Handler, sync=self))
                server.daemon_threads = True
                self._server, self.port = server, int(server.server_address[1])
                self._spawn(server.serve_forever, "http")
                self._say(f"live API: http://127.0.0.1:{self.port}/api/live")
            except Exception as exc:
                self._say(f"HTTP не поднялся ({exc}); файловый канал работает")
        return self

    def _spawn(self, target: Any, name: str) -> None:
        thread = threading.Thread(target=target, name=f"nova-{name}", daemon=True)
        thread.start()
        self._threads.append(thread)

    def close(self, final_push: bool = True) -> None:
        with self._lock:
            self._s["status"], self._s["updated_at"] = "finished", time.time()
        self._stop.set()
        try:
            self.flush()
        except Exception:
            pass
        if self._server is not None:
            try:
                self._server.shutdown()
                self._server.server_close()
            except Exception:
                pass
        for thread in self._threads:
            thread.join(timeout=5)
        if final_push and self._github:
            self.push()
        self._say("closed")

    def __enter__(self) -> LiveSync:
        return self.start()

    def __exit__(self, *_: object) -> None:
        self.close()
