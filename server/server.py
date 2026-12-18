"""Server di trascrizione per BWAListen: Parakeet TDT 0.6B v3 con sherpa-onnx."""
SHA256 = "a2bc508667e1016024d4a335627c1f3d866a0b9e70a2279fed299b18e756e3d1"
import ctypes, gc, hashlib, hmac, json, os, secrets, subprocess, tarfile, tempfile, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import numpy as np
import sherpa_onnx

NAME = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8"
URL = f"https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/{NAME}.tar.bz2"
FILES = ["encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"]
DATA = Path(os.environ.get("DATA_DIR", "/data"))
MODEL = Path(os.environ.get("MODEL_DIR", DATA / "model"))
PORT = int(os.environ.get("PORT", "8765"))
IDLE = int(os.environ.get("IDLE_SECONDS", "600"))
THREADS = int(os.environ.get("THREADS", "4"))
MAX_BYTES = 100 * 1024 * 1024
RATE = 16000

lock = threading.Lock()
recognizer = None
last_use = 0.0


def install_model():
    if all((MODEL / f).is_file() for f in FILES):
        return
    MODEL.mkdir(parents=True, exist_ok=True)
    archive = DATA / "model.tar.bz2"
    print("Scarico il modello (488 MB)...", flush=True)
    urllib.request.urlretrieve(URL, archive)
    digest = hashlib.sha256()
    with open(archive, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    if digest.hexdigest() != SHA256:
        archive.unlink()
        raise SystemExit("Download danneggiato: riavvia il container per riprovare.")
    print("Estraggo il modello...", flush=True)
    with tarfile.open(archive) as tar:
        for member in tar:
            name = Path(member.name).name
            if member.isfile() and name in FILES:
                partial = MODEL / (name + ".part")
                with tar.extractfile(member) as src, open(partial, "wb") as dst:
                    while block := src.read(1 << 20):
                        dst.write(block)
                partial.rename(MODEL / name)
    archive.unlink()


def load_token():
    if os.environ.get("TOKEN"):
        return os.environ["TOKEN"]
    path = DATA / "token.txt"
    if not path.is_file():
        path.write_text(secrets.token_hex(8))
        path.chmod(0o600)
    return path.read_text().strip()


def quietest(data, start, end, window):
    best, lowest = end, float("inf")
    for i in range(start, end - window + 1, window // 2):
        energy = float(np.dot(data[i:i + window], data[i:i + window]))
        if energy < lowest:
            best, lowest = i + window // 2, energy
    return best


def chunks(data):
    """Pezzi di circa 30 secondi tagliati nelle pause."""
    while len(data) >= RATE * 30:
        cut = quietest(data, RATE * 22, RATE * 30, RATE // 5)
        yield data[:cut]
        data = data[cut:]
    if len(data) > RATE // 10:
        yield data


def decode(path):
    # Solo il file locale: ffmpeg non deve seguire indirizzi scritti dentro l'audio
    out = subprocess.run(
        ["ffmpeg", "-v", "error", "-protocol_whitelist", "file", "-i", path, "-vn",
         "-ac", "1", "-ar", str(RATE), "-t", "3600", "-f", "f32le", "-"],
        capture_output=True, check=True, timeout=300,
    ).stdout
    return np.frombuffer(out, dtype=np.float32)


def transcribe(samples):
    global recognizer, last_use
    with lock:
        if recognizer is None:
            recognizer = sherpa_onnx.OfflineRecognizer.from_transducer(
                encoder=str(MODEL / FILES[0]), decoder=str(MODEL / FILES[1]),
                joiner=str(MODEL / FILES[2]), tokens=str(MODEL / FILES[3]),
                num_threads=THREADS, model_type="nemo_transducer",
            )
        parts = []
        for piece in chunks(samples):
            stream = recognizer.create_stream()
            stream.accept_waveform(RATE, piece)
            recognizer.decode_stream(stream)
            parts.append(stream.result.text.strip())
        last_use = time.time()
        return " ".join(p for p in parts if p)


def unload_when_idle():
    global recognizer
    while True:
        time.sleep(min(30, IDLE))
        with lock:
            if recognizer is not None and time.time() - last_use >= IDLE:
                recognizer = None
                gc.collect()
                try:
                    ctypes.CDLL("libc.so.6").malloc_trim(0)
                except OSError:
                    pass
                print("Modello rimosso dalla RAM", flush=True)


class Handler(BaseHTTPRequestHandler):
    timeout = 60
    token = ""

    def reply(self, code, **body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def authorized(self):
        given = self.headers.get("Authorization", "").encode("latin-1")
        if hmac.compare_digest(given, f"Bearer {self.token}".encode()):
            return True
        self.close_connection = True
        self.reply(401, error="token errato")
        return False

    def do_GET(self):
        if self.authorized():
            self.reply(200, ok=True)

    def do_POST(self):
        if not self.authorized():
            return
        if self.path != "/transcribe":
            return self.reply(404, error="indirizzo errato")
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = 0
        if not 0 < length <= MAX_BYTES:
            self.close_connection = True
            return self.reply(413, error="audio vuoto o troppo grande")
        with tempfile.NamedTemporaryFile() as f:
            f.write(self.rfile.read(length))
            f.flush()
            try:
                samples = decode(f.name)
            except subprocess.SubprocessError:
                return self.reply(415, error="audio non leggibile")
        start = time.time()
        try:
            text = transcribe(samples)
        except Exception as e:
            print("Errore:", e, flush=True)
            return self.reply(500, error="trascrizione non riuscita")
        print(f"{len(samples) / RATE:.0f}s di audio in {time.time() - start:.1f}s", flush=True)
        self.reply(200, text=text)


if __name__ == "__main__":
    DATA.mkdir(parents=True, exist_ok=True)
    Handler.token = load_token()
    install_model()
    threading.Thread(target=unload_when_idle, daemon=True).start()
    print(f"Pronto sulla porta {PORT}. Token per l'app: {Handler.token}", flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
