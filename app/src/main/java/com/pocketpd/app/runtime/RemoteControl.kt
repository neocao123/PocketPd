package com.pocketpd.app.runtime

import com.pocketpd.app.util.Settings
import java.net.InetSocketAddress
import java.security.MessageDigest

/**
 * App-level OSC remote control over the shared UDP bridge (master-slave
 * ready): the reserved `/pocketpd/` namespace is intercepted BEFORE the
 * generic pd forward and dispatched here, so reserved addresses never
 * collide with patch `[r …]` receivers.
 *
 * Safety model:
 *  - master switch `settings.remoteCtlEnabled` (default OFF). When off,
 *    reserved addresses fall through to the generic pd forward exactly as
 *    before this class existed — zero regression;
 *  - the bridge itself must also be on (`oscInEnabled`, same socket);
 *  - every command carries the pairing code as its FIRST argument;
 *    comparison is timing-safe. Unauthenticated traffic is dropped
 *    silently — no reply, no oracle;
 *  - an empty stored code refuses to arm (double check here even though
 *    SettingsActivity validates it).
 *
 * Replies go back to the packet's source address, not to the configured
 * OSC out target. A patch can loop back reserved addresses through
 * `[r OSC]` (App intercepts outbound reserved addresses): the same code
 * path, same code gate — loopback messages get no reply (nothing sensible
 * to answer).
 *
 * Console auto-push is independent of the pairing code: one-way telemetry
 * (`/pocketpd/console <line>` to the OSC out target) toggled by
 * `settings.consoleOscEnabled`, wired via [PdEngine.remoteConsoleListener].
 */
object RemoteControl {

    const val PREFIX = "/pocketpd/"

    /** The foreground patch host answers mode/patch queries. Implemented by
     *  EditorActivity (registered onCreate, cleared onDestroy); methods run
     *  on the main thread (OSC inbound is main-posted). */
    interface PatchController {
        /** "edit" | "run" | "lock" */
        fun modeState(): String

        /** "edit" | "run" | "lock" | "unlock" (leave LOCK → EDIT). Returns
         *  null on success, an error text otherwise. */
        fun setMode(request: String): String?

        /** Display name of the open patch (or "unsaved"). */
        fun patchName(): String

        /** Full patch as pd text (#N canvas / #X obj / #X connect …). */
        fun patchText(): String

        /** Replaces the document with [text] (EDIT-mode semantics: parse →
         *  swap → sessionDirty; pd rebuilds at the next RUN entry). Returns
         *  null on success, an error text otherwise. */
        fun applyPatchText(text: String): String?

        /** Fresh empty document; [name] (optional) pre-assigns the target
         *  file in the patch collection (materialized at the next save).
         *  Null = ok. */
        fun newPatch(name: String?): String?

        /** Saves: the open file in place, or a PatchStore copy under [name]
         *  (new/read-only cases). Returns the saved absolute path, null on
         *  failure (details go to the console). */
        fun savePatch(name: String?): String?
    }

    @Volatile var bridge: OscBridge? = null
    @Volatile var settings: Settings? = null

    /** The patch host. The dispatcher reads [PdEngine.remotePatchController]
     *  directly — EditorActivity registers there (the v350 round shipped a
     *  duplicate never-wired slot here; the E2E caught it). */
    val controller: PatchController? get() = PdEngine.remotePatchController

    /**
     * Dispatches one inbound message. @return true when consumed (the
     * caller must NOT forward it to pd). Round 1 surface: hello + mode;
     * patch get/set and console/get land in the next round.
     */
    fun handle(msg: OscCodec.OscMessage, sender: InetSocketAddress?): Boolean {
        if (!msg.address.startsWith(PREFIX)) return false
        val s = settings
        if (s == null || !s.remoteCtlEnabled || !s.oscInEnabled) return false
        val expected = s.remoteCtlCode
        if (expected.isEmpty()) {
            PdEngine.log("remote: enabled but no pairing code set - ${msg.address} dropped")
            return true
        }
        val given = (msg.args.firstOrNull() as? String) ?: ""
        if (!MessageDigest.isEqual(expected.toByteArray(), given.toByteArray())) {
            PdEngine.log("remote: bad code from ${sender?.address?.hostAddress} for ${msg.address}")
            return true
        }
        val cmd = msg.address.removePrefix(PREFIX)
        val args = msg.args.drop(1)
        when (cmd) {
            "hello" -> reply("/pocketpd/info", infoArgs(), sender)
            "mode" -> {
                val c = controller
                val req = (args.firstOrNull() as? String) ?: ""
                if (c == null) {
                    reply("/pocketpd/error", listOf("no editor open"), sender)
                } else {
                    val err = c.setMode(req)
                    if (err == null) reply("/pocketpd/ok", listOf("mode", c.modeState()), sender)
                    else reply("/pocketpd/error", listOf(err), sender)
                }
            }
            "patch/get" -> sendPatch(sender)
            "patch/set" -> applyPatch(args, sender)
            "patch/new" -> {
                val c = controller
                if (c == null) reply("/pocketpd/error", listOf("no editor open"), sender)
                else {
                    val err = c.newPatch(args.filterIsInstance<String>().firstOrNull())
                    if (err == null) reply("/pocketpd/ok", listOf("new", c.patchName()), sender)
                    else reply("/pocketpd/error", listOf(err), sender)
                }
            }
            "patch/save" -> {
                val c = controller
                if (c == null) reply("/pocketpd/error", listOf("no editor open"), sender)
                else {
                    val path = c.savePatch(args.filterIsInstance<String>().firstOrNull())
                    if (path == null) reply("/pocketpd/error", listOf("save failed (see console)"), sender)
                    else reply("/pocketpd/ok", listOf("saved", path), sender)
                }
            }
            "console/get" -> sendRecentConsole(sender)
            else -> reply("/pocketpd/error", listOf("unknown '$cmd'"), sender)
        }
        return true
    }

    private fun infoArgs(): List<String> {
        val c = controller
        return if (c == null) listOf("no-editor", "", "")
        else listOf(c.modeState(), c.patchName())
    }

    /** Full patch text as numbered chunks (UTF-8-safe, ≤1400 bytes each so
     *  no datagram fragments on typical Wi-Fi MTUs). */
    private fun sendPatch(sender: InetSocketAddress?) {
        val c = controller
        if (c == null) {
            reply("/pocketpd/error", listOf("no editor open"), sender)
            return
        }
        val chunks = chunkUtf8(c.patchText(), 1400)
        val n = chunks.size
        for ((k, text) in chunks.withIndex()) {
            reply("/pocketpd/patch/chunk", listOf(k + 1, n, text), sender)
        }
    }

    /** Applies a whole-patch text. Per the approved design, a request
     *  arriving in RUN/LOCK first switches back to EDIT (pd rebuild still
     *  happens only at the next RUN entry — audio is never restarted
     *  behind the sender's back). */
    private fun applyPatch(args: List<Any>, sender: InetSocketAddress?) {
        val c = controller
        if (c == null) {
            reply("/pocketpd/error", listOf("no editor open"), sender)
            return
        }
        val text = args.filterIsInstance<String>().joinToString("")
        if (text.isBlank()) {
            reply("/pocketpd/error", listOf("empty patch text"), sender)
            return
        }
        if (c.modeState() != "edit") c.setMode("edit")
        val err = c.applyPatchText(text)
        if (err == null) reply("/pocketpd/ok", listOf("patch", c.modeState()), sender)
        else reply("/pocketpd/error", listOf(err), sender)
    }

    /** Recent console lines (oldest first) as a /pocketpd/console burst. */
    private fun sendRecentConsole(sender: InetSocketAddress?) {
        for (cl in PdEngine.consoleSnapshot().takeLast(50)) {
            reply("/pocketpd/console", listOf(cl.text), sender)
        }
    }

    private fun chunkUtf8(s: String, max: Int): List<String> {
        val bytes = s.toByteArray(Charsets.UTF_8)
        if (bytes.size <= max) return listOf(s)
        val out = mutableListOf<String>()
        var i = 0
        while (i < bytes.size) {
            var end = minOf(i + max, bytes.size)
            // never split a multibyte sequence: back off over continuation bytes
            while (end > i && end < bytes.size && (bytes[end].toInt() and 0xC0) == 0x80) end--
            out.add(String(bytes, i, end - i, Charsets.UTF_8))
            i = end
        }
        return out
    }

    /** Replies go to the packet source; loopback (sender == null) is silent. */
    private fun reply(address: String, args: List<Any>, sender: InetSocketAddress?) {
        val b = bridge ?: return
        val s = sender ?: return
        b.send(OscCodec.OscMessage(address, args), s.address?.hostAddress ?: return, s.port)
    }

    /** Console auto-push to the OSC out target (settings-gated, no code). */
    fun onConsoleLine(line: String) {
        val s = settings ?: return
        if (!s.consoleOscEnabled) return
        val b = bridge ?: return
        b.send(OscCodec.OscMessage(PREFIX + "console", listOf(line)), s.oscOutHost, s.oscOutPort)
    }
}
