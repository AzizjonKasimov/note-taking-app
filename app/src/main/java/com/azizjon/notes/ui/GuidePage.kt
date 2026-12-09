package com.azizjon.notes.ui

/**
 * What the guide viewer adds to a page before it shows it. A cooking guide keeps the screen on while
 * a timer runs (`navigator.wakeLock`) and vibrates when one ends (`navigator.vibrate`), but a
 * WebView has no Screen Wake Lock, and its vibrations depend on the WebView's version. So a small
 * script, run before the page's own, hands both to the app through [BRIDGE] ([GuideBridge]); the
 * page itself stays as its maker built it.
 */
object GuidePage {
    /** The name of the app's object in the page. */
    const val BRIDGE = "NotesGuide"

    /** The longest vibration the page may ask for, in all, and the most steps it may have. */
    private const val MAX_TOTAL_MS = 30_000L
    private const val MAX_STEPS = 21

    /**
     * `navigator.wakeLock.request('screen')` asks the app to keep the screen on, and releasing the
     * lock lets it go off again; `navigator.vibrate(pattern)` asks the app to vibrate. A lock does not
     * end when the page is hidden, as the browser's does: the app's screen-on flag only works while
     * the page shows anyway.
     */
    val SCRIPT = """
        (function () {
          var app = window.$BRIDGE;
          if (!app) return;
          function Lock() { this.type = 'screen'; this.released = false; this.onrelease = null; this._listeners = []; }
          Lock.prototype.addEventListener = function (type, fn) { if (type === 'release') this._listeners.push(fn); };
          Lock.prototype.removeEventListener = function (type, fn) {
            this._listeners = this._listeners.filter(function (f) { return f !== fn; });
          };
          Lock.prototype.release = function () {
            if (!this.released) {
              this.released = true;
              app.keepScreenOn(false);
              var lock = this, event = { type: 'release', target: lock };
              this._listeners.concat(this.onrelease ? [this.onrelease] : []).forEach(function (fn) {
                try { fn.call(lock, event); } catch (e) {}
              });
            }
            return Promise.resolve();
          };
          var wakeLock = { request: function () { app.keepScreenOn(true); return Promise.resolve(new Lock()); } };
          function vibrate(pattern) {
            var list = Array.isArray(pattern) ? pattern : [pattern];
            app.vibrate(list.map(function (n) { return Math.max(0, Math.round(Number(n) || 0)); }).join(','));
            return true;
          }
          try { Object.defineProperty(navigator, 'wakeLock', { value: wakeLock, configurable: true }); } catch (e) {}
          try { Object.defineProperty(navigator, 'vibrate', { value: vibrate, configurable: true, writable: true }); } catch (e) {}
        })();
    """.trimIndent()

    private val HEAD_END = Regex("""</head\s*>""", RegexOption.IGNORE_CASE)
    private val BODY_START = Regex("""<body\b""", RegexOption.IGNORE_CASE)

    /** [html] with [SCRIPT] at the end of its head, so it runs before any script of the page. */
    fun prepare(html: String): String {
        val tag = "<script>\n$SCRIPT\n</script>\n"
        val at = HEAD_END.find(html)?.range?.first ?: BODY_START.find(html)?.range?.first
        return if (at != null) html.substring(0, at) + tag + html.substring(at) else tag + html
    }

    /**
     * A web vibration pattern ("400,200,400": on, off, on, in milliseconds) as Android's waveform
     * timings, which start with a pause: [0, 400, 200, 400]. Null for a pattern that vibrates not at
     * all, which stops any vibration, as `navigator.vibrate(0)` does. Kept to [MAX_TOTAL_MS] in all.
     */
    fun vibrationTimings(pattern: String): LongArray? {
        val steps = pattern.split(',').mapNotNull { it.trim().toLongOrNull() }.map { it.coerceAtLeast(0) }.take(MAX_STEPS)
        if (steps.none { it > 0 }) return null
        var left = MAX_TOTAL_MS
        val kept = steps.map { step -> minOf(step, left).also { left -= it } }
        return longArrayOf(0) + kept.dropLastWhile { it == 0L }.toLongArray()
    }
}
