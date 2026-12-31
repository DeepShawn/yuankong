package com.aicode.lancmd

import android.content.Context
import com.tesseraui.foundation.TesseraShape
import org.json.JSONObject

data class Target(val host: String, val port: Int, val name: String, val agentId: String, val uuid: String = "") {
    /** Preferred identity: UUID from new receivers, legacy machine code otherwise. */
    val identity: String get() = uuid.ifBlank { agentId }
}

/** 设备标识、上次连接的电脑与连接凭据。 */
object Prefs {

    private const val FILE = "lancmd"
    private const val KEY_CLIENT_ID = "client_id"
    private const val KEY_TOKENS = "tokens"
    private const val KEY_HOST = "last_host"
    private const val KEY_PORT = "last_port"
    private const val KEY_NAME = "last_name"
    private const val KEY_AGENT_ID = "last_agent_id"
    private const val KEY_UUID = "last_uuid"
    private const val KEY_SELECTED = "explicit_target"
    private const val KEY_UPLOAD_DIR = "upload_dir"
    private const val KEY_TONE = "theme_tone"
    private const val KEY_UPDATE_CHECK = "update_last_check"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @Synchronized fun clientId(ctx: Context): String {
        val p = sp(ctx)
        val cached = p.getString(KEY_CLIENT_ID, null)
        if (cached != null) return cached
        val id = "and-" + java.util.UUID.randomUUID().toString()
        p.edit().putString(KEY_CLIENT_ID, id).apply()
        return id
    }

    fun target(ctx: Context): Target? {
        val p = sp(ctx)
        val host = p.getString(KEY_HOST, null) ?: return null
        return Target(
            host = host,
            port = p.getInt(KEY_PORT, com.aicode.lancmd.net.TCP_PORT),
            name = p.getString(KEY_NAME, host) ?: host,
            agentId = p.getString(KEY_AGENT_ID, "") ?: "",
            uuid = p.getString(KEY_UUID, "") ?: ""
        )
    }

    private fun targetEditor(ctx:Context,t:Target) = sp(ctx).edit()
            .putString(KEY_HOST, t.host)
            .putInt(KEY_PORT, t.port)
            .putString(KEY_NAME, t.name)
            .putString(KEY_AGENT_ID, t.agentId)
            .putString(KEY_UUID, t.uuid)
    fun saveTarget(ctx: Context, t: Target) { targetEditor(ctx,t).apply() }
    fun selectTarget(ctx: Context,t:Target) { targetEditor(ctx,t).putBoolean(KEY_SELECTED,true).apply() }
    fun explicitlySelected(ctx:Context)=sp(ctx).getBoolean(KEY_SELECTED,false)

    /** Identity of the currently selected computer (UUID preferred, legacy code as fallback). */
    fun identity(ctx: Context): String = target(ctx)?.identity.orEmpty()

    private fun tokens(ctx: Context): JSONObject = try {
        JSONObject(sp(ctx).getString(KEY_TOKENS, null) ?: "{}")
    } catch (_: org.json.JSONException) {
        // The parser exception can contain the original JSON, including keys.
        throw IllegalStateException("手机连接记录损坏，请清除连接记录后重新配对")
    }

    // A legacy address holds a string. After a verified UUID handshake it
    // becomes a reference, so changing a key updates every known interface.
    fun token(ctx: Context, computer: Target, candidate: String = computer.host): String {
        val map = tokens(ctx)
        val uuid = computer.uuid
        if (uuid.isNotBlank()) {
            map.optString("uuid/$uuid").takeIf { it.isNotBlank() }?.let { return it }
        }
        fun at(host: String): String {
            val entry = map.opt("$host:${computer.port}")
            if (entry is String) return entry
            val owner = (entry as? JSONObject)?.optString("uuid").orEmpty()
            if (owner.isBlank() || (uuid.isNotBlank() && owner != uuid)) return ""
            return map.optString("uuid/$owner")
        }
        // First reconnect after upgrading from address-only storage. Discovery
        // may already have found a new address for the last verified UUID.
        val last = target(ctx)
        if (uuid.isNotBlank() && last?.uuid == uuid && last.port == computer.port) {
            at(last.host).takeIf { it.isNotBlank() }?.let { return it }
        }
        return at(candidate).ifEmpty { at(computer.host) }
    }

    fun token(ctx: Context, host: String, port: Int) = token(ctx, Target(host, port, "", ""))

    @Synchronized fun saveToken(ctx: Context, host: String, port: Int, token: String) {
        val map = tokens(ctx).put("$host:$port", token)
        sp(ctx).edit().putString(KEY_TOKENS, map.toString()).apply()
    }

    /** Called on the connection worker only after validating the handshake. */
    @Synchronized fun saveConnection(ctx: Context, computer: Target, token: String) {
        val edit = targetEditor(ctx, computer)
        if (token.isNotBlank()) {
            val map = tokens(ctx)
            val address = "${computer.host}:${computer.port}"
            if (computer.uuid.isNotBlank()) {
                map.put("uuid/${computer.uuid}", token)
                map.put(address, JSONObject().put("uuid", computer.uuid))
            } else {
                map.put(address, token)
            }
            edit.putString(KEY_TOKENS, map.toString())
        }
        check(edit.commit()) { "无法保存电脑连接记录" }
    }

    fun uploadDir(ctx: Context): String = sp(ctx).getString(KEY_UPLOAD_DIR, "") ?: ""

    fun saveUploadDir(ctx: Context, dir: String) {
        sp(ctx).edit().putString(KEY_UPLOAD_DIR, dir).apply()
    }

    internal fun appearance(ctx: Context): Appearance {
        val prefs = sp(ctx)
        val savedShape = TesseraShape.entries.firstOrNull { it.name == prefs.getString("tessera_shape", null) }
        val savedMode = ColorMode.entries.firstOrNull { it.name == prefs.getString("tessera_color", null) }
        val shape = savedShape ?: when (prefs.getString("ui_style", null)) {
            "miuix" -> TesseraShape.Round
            "glass" -> TesseraShape.Flow
            else -> if (BuildConfig.FLAVOR == "liquid") TesseraShape.Flow else TesseraShape.Tile
        }
        val colorMode = savedMode ?: when (prefs.getString(KEY_TONE, null)) {
            "paper", "porcelain" -> ColorMode.LIGHT
            "deep", "navy", "graphite", "black" -> ColorMode.DARK
            else -> ColorMode.SYSTEM
        }
        return Appearance(shape, colorMode, prefs.getBoolean("tessera_contrast", false))
    }

    internal fun saveAppearance(ctx: Context, appearance: Appearance) {
        sp(ctx).edit()
            .putString("tessera_shape", appearance.shape.name)
            .putString("tessera_color", appearance.colorMode.name)
            .putBoolean("tessera_contrast", appearance.highContrast)
            .apply()
    }

    /** 上次检查安卓更新的时间（毫秒）；0 表示从未检查。 */
    fun lastUpdateCheck(ctx: Context): Long = sp(ctx).getLong(KEY_UPDATE_CHECK, 0L)

    fun markUpdateChecked(ctx: Context) {
        sp(ctx).edit().putLong(KEY_UPDATE_CHECK, System.currentTimeMillis()).apply()
    }

    internal fun cameraAlertStyle(ctx: Context): CameraAlertStyle =
        CameraAlertStyle.entries.firstOrNull { it.name == sp(ctx).getString("camera_alert_style", null) }
            ?: CameraAlertStyle.NOTIFICATION

    internal fun saveCameraAlertStyle(ctx: Context, style: CameraAlertStyle) {
        sp(ctx).edit().putString("camera_alert_style", style.name).apply()
    }

    fun forget(ctx: Context) {
        sp(ctx).edit()
            .remove(KEY_TOKENS)
            .remove(KEY_HOST)
            .remove(KEY_PORT)
            .remove(KEY_NAME)
            .remove(KEY_AGENT_ID)
            .remove(KEY_UUID)
            .remove(KEY_SELECTED)
            .apply()
    }
}
