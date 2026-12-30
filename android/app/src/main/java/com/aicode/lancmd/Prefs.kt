package com.aicode.lancmd

import android.content.Context
import com.tesseraui.foundation.TesseraShape

data class Target(val host: String, val port: Int, val name: String, val agentId: String, val uuid: String = "") {
    /** Preferred identity: UUID from new receivers, legacy machine code otherwise. */
    val identity: String get() = uuid.ifBlank { agentId }
}

/** 设备标识、上次连接的电脑与连接凭据。首次连接自动登记，之后凭据验证重连。 */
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

    fun clientId(ctx: Context): String {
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

    fun token(ctx: Context, host: String, port: Int): String {
        val raw = sp(ctx).getString(KEY_TOKENS, null) ?: return ""
        return try {
            org.json.JSONObject(raw).optString("$host:$port", "")
        } catch (_: Exception) {
            ""
        }
    }

    fun saveToken(ctx: Context, host: String, port: Int, token: String) {
        val p = sp(ctx)
        val map = try {
            org.json.JSONObject(p.getString(KEY_TOKENS, null) ?: "{}")
        } catch (_: Exception) {
            org.json.JSONObject()
        }
        map.put("$host:$port", token)
        p.edit().putString(KEY_TOKENS, map.toString()).apply()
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
