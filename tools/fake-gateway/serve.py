"""A stand-in for the AI gateway, so the assistant box can be tried on an emulator.

The app sends each assistant turn to the user's own AI gateway, which runs the model. This answers
those requests on the PC instead: every message gets the same reply at once, with no tool calls, so
the box can be checked (a reply, Stop, a wrong key, a copy) without the real gateway or a model.
It listens on 127.0.0.1 only; an emulator reaches it at http://10.0.2.2:<port>.

    python -I tools/fake-gateway/serve.py --key <made-up key> --reply "Hi Sam,\\nThank you for today."

Build the debug app for it with `gradlew assembleDebug -Pgateway.url=http://10.0.2.2:<port>`, and
type the same made-up key under Settings, Assistant. Nothing here is a real secret: use a made-up
key, never the gateway's. Requests with another key get 401 and the key is never printed.
"""

import argparse
import json
import sys
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TURNS = "/v1/agent/turns"


class Handler(BaseHTTPRequestHandler):
    key = ""
    reply = ""
    delay = 0.0
    protocol_version = "HTTP/1.1"

    def do_POST(self) -> None:
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else b""
        if self.headers.get("Authorization", "") != f"Bearer {self.key}":
            self.answer(401, {"error": "unauthorized"})
            return
        path = self.path.split("?")[0]
        if path.endswith("/cancel"):
            self.answer(204, None)
            return
        if path != TURNS and not (path.startswith(TURNS + "/") and path.endswith("/results")):
            self.answer(404, {"error": "not_found"})
            return
        if path == TURNS:
            self.describe(body)
        time.sleep(self.delay)
        self.answer(200, {
            "turn_id": str(uuid.uuid4()),
            "status": "done",
            "text": self.reply,
            "tool_calls": 0,
            "duration_ms": int(self.delay * 1000),
        })

    def describe(self, body: bytes) -> None:
        # Sizes and choices only: the input holds the notes the app sent.
        try:
            turn = json.loads(body or b"{}")
        except ValueError:
            turn = {}
        print(
            f"turn: model={turn.get('model', '-')} effort={turn.get('effort', '-')} "
            f"input={len(turn.get('input', ''))} chars, images={len(turn.get('images', []))}",
            flush=True,
        )

    def answer(self, status: int, payload) -> None:
        data = b"" if payload is None else json.dumps(payload).encode("utf-8")
        self.send_response(status)
        if data:
            self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, format: str, *args) -> None:
        sys.stderr.write("%s\n" % (format % args))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--key", required=True, help="the made-up key the app must send")
    parser.add_argument(
        "--reply",
        default="Here is a message you can send:\\nHi Sam, thank you for the coffee today. Can we meet again next week?",
        help="the reply to every message; \\n starts a new line",
    )
    parser.add_argument("--delay", type=float, default=1.0, help="seconds before each answer")
    parser.add_argument("--port", type=int, default=8772)
    args = parser.parse_args()
    Handler.key = args.key
    Handler.reply = args.reply.replace("\\n", "\n")
    Handler.delay = args.delay
    server = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    print(f"Fake gateway on http://127.0.0.1:{args.port} (emulator: http://10.0.2.2:{args.port})", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
