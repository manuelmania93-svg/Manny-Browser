from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import struct, zlib, time
from pathlib import Path
def _png(w, h):
    raw = b''.join(b'\x00' + b'\x30\x60\xc0' * w for _ in range(h))
    def chunk(t, d):
        c = struct.pack('>I', len(d)) + t + d
        return c + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw)) + chunk(b'IEND', b'')
class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == '/ads.js':
            # Fake ad script, requested via the emulator's host alias 10.0.2.2 so
            # the seeded host rule ||10.0.2.2^ can block it deterministically.
            payload=b"document.getElementById('marker').textContent='AD-LOADED';document.title='AD-LOADED';"
            self.send_response(200)
            self.send_header('Content-Type','application/javascript')
        elif self.path == '/download':
            payload=b'Manny Browser neutral download fixture\n'
            self.send_response(200)
            self.send_header('Content-Type','application/octet-stream')
            self.send_header('Content-Disposition','attachment; filename=manny-test.txt')
        elif self.path == '/jump-landing':
            payload=b'<h1>Cross-site landing fixture</h1>'
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/cross-site-302':
            payload=b''
            self.send_response(302)
            self.send_header('Location','http://127.0.0.1:8765/jump-landing')
        elif self.path == '/same-site-302':
            payload=b''
            self.send_response(302)
            self.send_header('Location','/second')
        elif self.path == '/no-bump':
            payload=b'''<!doctype html><meta name="viewport" content="width=device-width">
            <h1>Stay on this fixture</h1><p><a href="/cross-site-302">Follow redirects</a></p>
            <p><a href="http://127.0.0.1:8765/jump-landing">Actual other-site link</a></p>
            <p><a href="/same-site-302">Local redirect link</a></p>
            <p><button onclick="setTimeout(function(){location.href='http://127.0.0.1:8765/jump-landing'},100)">Play without a link</button></p>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/popup-ad-test':
            payload=b'''<!doctype html><meta name="viewport" content="width=device-width">
            <h1>Popup-only filter fixture</h1><p><button onclick="window.open('/popup-ad-target')">Open filtered popup</button></p>
            <p><a href="/popup-ad-target">Visit the page directly</a></p>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/popup-ad-target':
            payload=b'<h1>Normal page fixture</h1>'
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/notifications':
            payload=b'''<!doctype html><meta name="viewport" content="width=device-width"><h1>Manny notification fixture</h1>
            <p><a href="/notification.bin">Get notification test file</a></p>
            <p><a href="/notification.m3u8">Get notification test stream</a></p>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/notification.bin':
            payload=b'Manny Browser notification test file\n' * 256
            self.send_response(200)
            self.send_header('Content-Type','application/octet-stream')
            self.send_header('Content-Disposition','attachment; filename=manny-notification.bin')
        elif self.path == '/notification.m3u8':
            payload=b'#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1.0,\n/notification.ts\n#EXT-X-ENDLIST\n'
            self.send_response(200)
            self.send_header('Content-Type','application/vnd.apple.mpegurl')
            self.send_header('Content-Disposition','attachment; filename=manny-notification.m3u8')
        elif self.path == '/notification.ts':
            payload=(Path(__file__).parent / 'fixtures' / 'manny-notification.ts').read_bytes()
            self.send_response(200)
            self.send_header('Content-Type','video/mp2t')
        elif self.path == '/media-test':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny media fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Media fixture</h1><video src="/clip.mp4" width="300" height="160" controls preload="auto"></video><br><img src="/big.png" width="300" height="300"><img src="/tiny.png" width="20" height="20"></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path.startswith('/media-frame-test'):
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny media frame fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Media frame fixture</h1><p>The player below is a cross-origin frame, like an embedded host.</p><iframe src="http://127.0.0.1:8765/media-frame-player" width="320" height="200" style="border:0" allow="autoplay"></iframe></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path.startswith('/media-frame-player'):
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Player frame fixture</title></head><body style="margin:0;background:#000"><video src="http://127.0.0.1:8765/stream/abcdefghijkl?token=fixture" width="320" height="200" controls autoplay muted playsinline preload="auto"></video></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path.startswith('/stream/'):
            payload=b'\x00\x00\x00\x18ftypmp42\x00\x00\x00\x00mp42isom' + b'manny-frame-media-fixture' * 40
            self.send_response(200)
            self.send_header('Content-Type','video/mp4')
        elif self.path == '/clip.mp4':
            payload=b'\x00\x00\x00\x18ftypmp42\x00\x00\x00\x00mp42isom' + b'manny-media-fixture' * 40
            self.send_response(200)
            self.send_header('Content-Type','video/mp4')
        elif self.path == '/big.png':
            payload=_png(320, 320)
            self.send_response(200)
            self.send_header('Content-Type','image/png')
        elif self.path == '/tiny.png':
            payload=_png(20, 20)
            self.send_response(200)
            self.send_header('Content-Type','image/png')
        elif self.path == '/adblock-test':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny adblock fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Adblock fixture</h1><div id="marker">AD-PENDING</div><div class="ad-banner">SHOULD-BE-HIDDEN</div><script>function mark(t){document.getElementById('marker').textContent=t;document.title=t;}</script><script src="http://10.0.2.2:8765/ads.js" onerror="mark('AD-BLOCKED')"></script></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/popup-test':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny popup fixture</title><script>window.onload=function(){window.open('http://127.0.0.1:8765/popup-land');};</script></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Popup fixture</h1><a href="http://127.0.0.1:8765/popup-land" target="_blank">Open with gesture</a></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/third.js':
            payload=b"document.getElementById('m').textContent+=' THIRD-RAN';"
            self.send_response(200)
            self.send_header('Content-Type','application/javascript')
            self.send_header('Cache-Control','no-store')
        elif self.path == '/same.js':
            payload=b"document.getElementById('m').textContent+=' SAME-RAN';"
            self.send_response(200)
            self.send_header('Content-Type','application/javascript')
        elif self.path == '/strict-test':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny strict fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Strict fixture</h1><div id="m">PENDING</div><script src="/same.js"></script><script src="http://127.0.0.1:8765/third.js"></script></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
            self.send_header('Cache-Control','no-store')
        elif self.path == '/strict-video':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny strict video fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Strict video fixture</h1><div id="m">PENDING</div><video controls width="300" height="120" src="/movie.mp4"></video><script src="http://127.0.0.1:8765/third.js"></script></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
            self.send_header('Cache-Control','no-store')
        elif self.path == '/voice-ad':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny voice ad fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Voice ad fixture</h1><p>KEEP-ME-VISIBLE</p><script>setTimeout(function(){var d=document.createElement('div');d.style.cssText='position:fixed;right:10px;bottom:120px;width:260px;height:90px;background:#fff;border:2px solid #444;z-index:99999';d.innerHTML='<b>You have (2) Voice Messages</b>';document.body.appendChild(d);},600);</script></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/popup-download':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny popup download fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Popup download fixture</h1><button style="font-size:32px;padding:30px" onclick="window.open('/dl/fake.apk')">Get file</button></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/popup-download-offsite':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny offsite download fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Offsite download fixture</h1><a style="font-size:32px" href="/dl" onclick="window.open('http://127.0.0.1:8765/dl/fake2.apk');return false;">Offsite file</a></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/dl/redirect':
            payload=b''
            self.send_response(302)
            self.send_header('Location','http://127.0.0.1:8765/dl/fake2.apk')
        elif self.path == '/dl/fake.apk' or self.path == '/dl/fake2.apk':
            name=b'manny-popup-dl.apk' if self.path.endswith('fake.apk') else b'manny-offsite-dl.apk'
            payload=b'PK fake apk fixture bytes'
            self.send_response(200)
            self.send_header('Content-Type','application/vnd.android.package-archive')
            self.send_header('Content-Disposition','attachment; filename='+name.decode())
        elif self.path == '/popup-ask':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny popup ask fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Popup ask fixture</h1><button style="font-size:32px;padding:30px" onclick="window.open('http://127.0.0.1:8765/popup-land')">Play video</button></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path.startswith('/ad-path/banner.js'):
            payload=b"document.getElementById('marker').textContent='PATH-AD-LOADED';"
            self.send_response(200)
            self.send_header('Content-Type','application/javascript')
        elif self.path == '/adblock-v2-test':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Manny adblock v2 fixture</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Adblock v2 fixture</h1><div id="marker">PATH-AD-PENDING</div><div class="sponsor-box">SITE-RULE-SHOULD-HIDE</div><div class="keep-box">KEEP-ME-VISIBLE</div><script src="/ad-path/banner.js"></script></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/redirect-test':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Redirect fixture</title><script>setTimeout(function(){location.href='http://127.0.0.1:8765/popup-land';},2500);</script></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Redirect fixture</h1><p>STAYING-HERE</p></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        elif self.path == '/popup-land':
            payload=b'''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Popup landing</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>Popup landing</h1></body></html>'''
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        else:
            second=self.path=='/second'
            payload=('''<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>%s</title></head><body style="font:24px sans-serif;background:#fff;color:#111"><h1>%s</h1><p>Neutral browser fixture for navigation and find.</p><a href="/second">Second page</a><br><br><a href="/download">Download fixture</a></body></html>''' % ('Second fixture' if second else 'Manny fixture','Second fixture' if second else 'Manny fixture')).encode()
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
        self.send_header('Content-Length',str(len(payload)))
        self.end_headers()
        try:
            if self.path in ('/notification.bin','/notification.ts'):
                # Hand WebView enough bytes to recognize the attachment immediately, but
                # keep the subsequent real DownloadManager / stream job active for the start assertion.
                self.wfile.write(payload[:2048])
                self.wfile.flush()
                time.sleep(8)
                payload = payload[2048:]
            self.wfile.write(payload)
        except (BrokenPipeError, ConnectionResetError):
            pass  # WebView stops reading attachments when handing them to DownloadManager.
    def do_HEAD(self):
        if self.path == '/dl/fake.apk' or self.path == '/dl/fake2.apk':
            name='manny-popup-dl.apk' if self.path.endswith('fake.apk') else 'manny-offsite-dl.apk'
            self.send_response(200)
            self.send_header('Content-Type','application/vnd.android.package-archive')
            self.send_header('Content-Disposition','attachment; filename='+name)
            self.send_header('Content-Length','25')
        else:
            self.send_response(405)
        self.end_headers()

ThreadingHTTPServer(('0.0.0.0',8765),Handler).serve_forever()
