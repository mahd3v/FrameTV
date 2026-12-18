package com.moviebox.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * پنل کاربری فریم روی Supabase: ثبت‌نام/ورود با نام کاربری (ایمیل مصنوعی
 * username@frame.app)، پروفایل و همگام‌سازی علاقه‌مندی‌ها/ادامه تماشا در
 * جدول profiles با RLS. دیتابیس داخل اپ و ریپو نیست؛ اپ فقط آدرس پروژه،
 * کلید publishable پیش‌فرض داخل اپ است (با RLS امن است) و فقط توکن ورود نگه داشته می‌شود.
 * جدول و سیاست‌ها با فایل frame-supabase.sql در SQL Editor ساخته می‌شوند.
 */
object Account {
    const val DEFAULT_URL = "https://scnqbiytlodrsazuyuih.supabase.co"
    private const val DEFAULT_PUBLISHABLE_KEY = "sb_publishable_5z79A8cu1kj4vDxoa9rXVw_Sx5kpIlu"

    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val usernameRe = Regex("^[a-z0-9_]{3,20}$")

    fun url(c: Context) = Prefs.get(c, "supabase_url").trim().trimEnd('/').ifBlank { DEFAULT_URL }
    fun setUrl(c: Context, v: String) = Prefs.set(c, "supabase_url", v.trim().trimEnd('/'))
    fun anonKey(c: Context) = Prefs.get(c, "supabase_anon_key").trim().ifBlank { DEFAULT_PUBLISHABLE_KEY }
    fun setAnonKey(c: Context, v: String) = Prefs.set(c, "supabase_anon_key", v.trim())
    fun isConfigured(c: Context) = anonKey(c).isNotBlank()

    fun token(c: Context) = Prefs.get(c, "account_token")
    private fun refreshToken(c: Context) = Prefs.get(c, "account_refresh")
    fun uid(c: Context) = Prefs.get(c, "account_uid")
    fun isLoggedIn(c: Context) = token(c).isNotBlank() && uid(c).isNotBlank()
    fun username(c: Context) = Prefs.get(c, "account_username")
    fun name(c: Context) = Prefs.get(c, "account_name")
    fun avatar(c: Context) = Prefs.get(c, "account_avatar")

    private fun str(o: JSONObject?, k: String): String =
        if (o == null || o.isNull(k)) "" else o.optString(k)

    private fun saveSession(c: Context, obj: JSONObject) {
        Prefs.set(c, "account_token", str(obj, "access_token"))
        str(obj, "refresh_token").ifBlank { null }?.let { Prefs.set(c, "account_refresh", it) }
        val user = obj.optJSONObject("user")
        if (user != null) {
            Prefs.set(c, "account_uid", str(user, "id"))
            val meta = user.optJSONObject("user_metadata")
            str(meta, "username").ifBlank { null }?.let { Prefs.set(c, "account_username", it) }
            str(meta, "display_name").ifBlank { null }?.let { Prefs.set(c, "account_name", it) }
        }
    }
    private fun saveProfile(c: Context, row: JSONObject) {
        Prefs.set(c, "account_username", str(row, "username"))
        Prefs.set(c, "account_name", str(row, "display_name"))
        Prefs.set(c, "account_avatar", str(row, "avatar"))
    }
    private fun clearSession(c: Context) {
        listOf("account_token", "account_refresh", "account_uid",
            "account_username", "account_name", "account_avatar")
            .forEach { Prefs.set(c, it, "") }
    }
    fun logout(c: Context) {
        val app = c.applicationContext
        val tok = token(c); val key = anonKey(c); val base = url(c)
        clearSession(c)
        if (tok.isNotBlank() && key.isNotBlank()) Thread {
            runCatching {
                http.newCall(Request.Builder().url("$base/auth/v1/logout")
                    .header("apikey", key).header("Authorization", "Bearer $tok")
                    .post("{}".toRequestBody(jsonType)).build()).execute().close()
            }
        }.start()
    }

    private data class Resp(val code: Int, val text: String) {
        val ok get() = code in 200..299
        val obj: JSONObject? get() = runCatching { JSONObject(text) }.getOrNull()
        val arr: JSONArray? get() = runCatching { JSONArray(text) }.getOrNull()
    }

    /** درخواست به Supabase Auth/REST؛ روی 401 یک بار توکن را تازه می‌کند. */
    private fun request(c: Context, method: String, path: String, body: JSONObject? = null,
                        auth: Boolean = false, retryRefresh: Boolean = true): Resp {
        val key = anonKey(c)
        if (key.isBlank()) return Resp(0, "")
        return try {
            val b = Request.Builder().url(url(c) + path)
                .header("apikey", key)
                .header("User-Agent", "FrameTV/1.0 Android")
                .header("Accept", "application/json")
            when {
                auth && token(c).isNotBlank() -> b.header("Authorization", "Bearer ${token(c)}")
                key.startsWith("eyJ") -> b.header("Authorization", "Bearer $key") // anon قدیمی (JWT)
                // کلید publishable جدید JWT نیست؛ فقط هدر apikey می‌رود
            }
            if (path.startsWith("/rest/v1/") && method != "GET")
                b.header("Prefer", "return=representation")
            when (method) {
                "POST" -> b.post((body ?: JSONObject()).toString().toRequestBody(jsonType))
                "PATCH" -> b.patch((body ?: JSONObject()).toString().toRequestBody(jsonType))
                "PUT" -> b.put((body ?: JSONObject()).toString().toRequestBody(jsonType))
            }
            http.newCall(b.build()).execute().use { r ->
                val resp = Resp(r.code, r.body?.string().orEmpty())
                if (resp.code == 401 && auth && retryRefresh && refreshSession(c) == null)
                    request(c, method, path, body, auth, retryRefresh = false)
                else resp
            }
        } catch (e: Exception) { Resp(-1, "") }
    }

    private fun errorOf(r: Resp): String {
        if (r.code == 0) return "اتصال حساب کاربری آماده نیست؛ اپ را به‌روزرسانی کن"
        if (r.code == -1) return "به Supabase وصل نشد؛ اینترنت را چک کن"
        val o = r.obj
        val raw = listOf("msg", "message", "error_description", "error", "hint")
            .firstNotNullOfOrNull { str(o, it).ifBlank { null } } ?: ""
        val low = raw.lowercase()
        return when {
            "invalid login credentials" in low -> "نام کاربری یا رمز عبور اشتباه است"
            "already registered" in low || "already exists" in low ->
                "این نام کاربری قبلاً ثبت شده؛ وارد شو یا نام دیگری انتخاب کن"
            "email not confirmed" in low ->
                "تأیید ایمیل در Supabase روشن است؛ در داشبورد Authentication > Providers > Email گزینه Confirm email را خاموش کن"
            "duplicate" in low || "unique" in low || "profiles_username" in low ->
                "این نام کاربری قبلاً گرفته شده؛ نام دیگری انتخاب کن"
            "password" in low && ("least" in low || "weak" in low || "short" in low) ->
                "رمز عبور کوتاه است؛ حداقل ۶ حرف بگذار"
            "rate limit" in low || r.code == 429 -> "تلاش‌ها زیاد شد؛ کمی صبر کن و دوباره امتحان کن"
            r.code == 401 || r.code == 403 ->
                "دسترسی حساب کاربری رد شد؛ دوباره تلاش کن"
            "profiles" in low && ("relation" in low || "schema cache" in low || "does not exist" in low) ->
                "جدول profiles ساخته نشده؛ فایل frame-supabase.sql را در SQL Editor اجرا کن"
            r.code == 404 -> "پاسخ Supabase پیدا نشد (404)؛ SQL راه‌اندازی را اجرا کرده‌ای؟"
            raw.isNotBlank() -> raw
            else -> "Supabase جواب نداد (${r.code})"
        }
    }

    private fun refreshSession(c: Context): String? {
        val rt = refreshToken(c)
        if (rt.isBlank()) return "نشست تمام شده؛ دوباره وارد شو"
        val r = request(c, "POST", "/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", rt))
        if (!r.ok || r.obj == null) { clearSession(c); return errorOf(r) }
        saveSession(c, r.obj!!)
        return null
    }

    private fun normalizeUsername(u: String) = u.trim().lowercase().removePrefix("@")
    private fun validate(username: String, password: String): String? = when {
        !usernameRe.matches(username) ->
            "نام کاربری باید ۳ تا ۲۰ حرف انگلیسی کوچک، عدد یا _ باشد"
        password.length < 6 -> "رمز عبور حداقل ۶ حرف باشد"
        else -> null
    }

    /** پروفایل را می‌خواند؛ اگر نبود (تریگر SQL نبوده) خودش می‌سازد. */
    private fun ensureProfile(c: Context, username: String, displayName: String): String? {
        val id = uid(c)
        if (id.isBlank()) return "نشست کامل نشد؛ دوباره وارد شو"
        val get = request(c, "GET",
            "/rest/v1/profiles?id=eq.$id&select=id,username,display_name,avatar", auth = true)
        if (!get.ok) return errorOf(get)
        val row = get.arr?.optJSONObject(0)
        if (row != null) { saveProfile(c, row); return null }
        val ins = request(c, "POST", "/rest/v1/profiles", JSONObject()
            .put("id", id).put("username", username)
            .put("display_name", displayName.ifBlank { username }), auth = true)
        if (!ins.ok) return errorOf(ins)
        ins.arr?.optJSONObject(0)?.let { saveProfile(c, it) }
        return null
    }

    fun register(c: Context, usernameRaw: String, password: String, name: String): String? {
        val username = normalizeUsername(usernameRaw)
        validate(username, password)?.let { return it }
        if (!isConfigured(c)) return errorOf(Resp(0, ""))
        // چک یکتا بودن نام کاربری قبل از ساخت حساب (اگر تابع SQL باشد)
        val avail = request(c, "POST", "/rest/v1/rpc/username_available",
            JSONObject().put("p_username", username))
        if (avail.ok && avail.text.trim() == "false")
            return "این نام کاربری قبلاً گرفته شده؛ نام دیگری انتخاب کن"
        val r = request(c, "POST", "/auth/v1/signup", JSONObject()
            .put("email", "$username@frame.app").put("password", password)
            .put("data", JSONObject().put("username", username)
                .put("display_name", name.trim().ifBlank { username })))
        if (!r.ok || r.obj == null) return errorOf(r)
        val obj = r.obj!!
        if (str(obj, "access_token").isBlank()) {
            val identities = obj.optJSONObject("user")?.optJSONArray("identities")
            return if (identities != null && identities.length() == 0)
                "این نام کاربری قبلاً ثبت شده؛ وارد شو یا نام دیگری انتخاب کن"
            else "حساب ساخته شد ولی نشست نیامد؛ تأیید ایمیل را در Supabase خاموش کن و وارد شو"
        }
        saveSession(c, obj)
        ensureProfile(c, username, name.trim())?.let { clearSession(c); return it }
        return null
    }

    fun login(c: Context, usernameRaw: String, password: String): String? {
        val username = normalizeUsername(usernameRaw)
        if (!usernameRe.matches(username)) return "نام کاربری را درست وارد کن"
        if (!isConfigured(c)) return errorOf(Resp(0, ""))
        val r = request(c, "POST", "/auth/v1/token?grant_type=password", JSONObject()
            .put("email", "$username@frame.app").put("password", password))
        if (!r.ok || r.obj == null) return errorOf(r)
        saveSession(c, r.obj!!)
        ensureProfile(c, username, username)?.let { return it }
        return null
    }

    fun refreshProfile(c: Context): String? {
        if (!isLoggedIn(c)) return null
        val r = request(c, "GET",
            "/rest/v1/profiles?id=eq.${uid(c)}&select=id,username,display_name,avatar", auth = true)
        if (!r.ok) return errorOf(r)
        val row = r.arr?.optJSONObject(0)
            ?: return ensureProfile(c, username(c), name(c))
        saveProfile(c, row)
        return null
    }

    private fun patchProfile(c: Context, body: JSONObject): String? {
        val r = request(c, "PATCH", "/rest/v1/profiles?id=eq.${uid(c)}", body, auth = true)
        if (!r.ok) return errorOf(r)
        r.arr?.optJSONObject(0)?.let { saveProfile(c, it) }
        return null
    }
    fun updateName(c: Context, name: String): String? =
        patchProfile(c, JSONObject().put("display_name", name.trim()))
    fun uploadAvatar(c: Context, dataUrl: String): String? =
        patchProfile(c, JSONObject().put("avatar", dataUrl))

    // ---------- همگام‌سازی ----------
    @Volatile private var syncing = false
    @Volatile private var lastSyncAt = 0L
    /** بعد از هر تغییر علاقه‌مندی/ادامه تماشا صدا زده می‌شود؛ بی‌صدا و در پس‌زمینه.
     *  ادامه تماشا هر چند ثانیه ذخیره می‌شود، پس سینک حداکثر هر ۳۰ ثانیه می‌رود. */
    fun syncSoon(c: Context) {
        if (!isLoggedIn(c) || !isConfigured(c) || syncing) return
        if (System.currentTimeMillis() - lastSyncAt < 30_000) return
        lastSyncAt = System.currentTimeMillis()
        syncing = true
        val app = c.applicationContext
        Thread {
            try { push(app) } finally { syncing = false }
        }.start()
    }
    fun push(c: Context): String? {
        if (!isLoggedIn(c)) return null
        val r = request(c, "PATCH", "/rest/v1/profiles?id=eq.${uid(c)}", JSONObject()
            .put("favorites", Library.favoritesJson(c))
            .put("continue_watching", Library.continueJson(c)), auth = true)
        if (!r.ok) return errorOf(r)
        if ((r.arr?.length() ?: 0) == 0) { // پروفایل نبوده؛ بساز و دوباره بفرست
            ensureProfile(c, username(c), name(c))?.let { return it }
            return push(c)
        }
        return null
    }
    /** از Supabase می‌گیرد و با محلی ادغام می‌کند، بعد نتیجه ادغام را پس می‌فرستد. */
    fun pullAndMerge(c: Context): String? {
        if (!isLoggedIn(c)) return null
        val r = request(c, "GET",
            "/rest/v1/profiles?id=eq.${uid(c)}&select=favorites,continue_watching", auth = true)
        if (!r.ok) return errorOf(r)
        val row = r.arr?.optJSONObject(0)
        if (row != null) Library.mergeFromServer(c,
            row.optJSONArray("favorites") ?: JSONArray(),
            row.optJSONArray("continue_watching") ?: JSONArray())
        return push(c)
    }

    /** عکس انتخابی را کوچک و به data URL تبدیل می‌کند تا در پروفایل ذخیره شود. */
    fun avatarDataUrl(c: Context, uri: Uri): String? = try {
        val bmp = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            ?: return null
        val size = 256
        val side = minOf(bmp.width, bmp.height)
        val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(square, size, size, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (e: Exception) { null }

    fun avatarBitmap(c: Context): Bitmap? {
        val a = avatar(c)
        if (!a.startsWith("data:image")) return null
        return runCatching {
            val bytes = Base64.decode(a.substringAfter("base64,"), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
}

@Composable
private fun AccountField(value: String, onChange: (String) -> Unit, label: String,
                         password: Boolean = false, ltr: Boolean = false) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(label, fontFamily = Vazir) },
        visualTransformation = if (password) PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else KeyboardType.Text),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
            focusedLabelColor = Red, unfocusedLabelColor = Silver,
            focusedBorderColor = Red, unfocusedBorderColor = Color(0xFF3A3C44),
            focusedContainerColor = Card, unfocusedContainerColor = Card))
}


private val SettingsCard = Color(0xFF101014)
private val SettingsBorder = Color(0xFF232329)
private val IconTileBg = Color(0xFF2A0D10)

@Composable
private fun SettingsIconTile(icon: ImageVector) {
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(13.dp)).background(IconTileBg)
        .border(1.dp, Color(0xFF4A151B), RoundedCornerShape(13.dp)),
        contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color(0xFFFF3B47), modifier = Modifier.size(27.dp))
    }
}

@Composable
private fun SettingsRow(icon: ImageVector, title: String, subtitle: String,
                        value: String? = null, valueRed: Boolean = false,
                        trailing: @Composable (() -> Unit)? = null,
                        onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SettingsCard)
        .border(1.dp, SettingsBorder, RoundedCornerShape(16.dp))
        .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
        .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SettingsIconTile(icon)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (subtitle.isNotBlank()) Text(subtitle, color = Color(0xFF9A9AA3),
                fontFamily = Vazir, fontSize = 12.sp)
        }
        if (trailing != null) trailing()
        else {
            if (!value.isNullOrBlank()) Text(value,
                color = if (valueRed) Color(0xFFFF3B47) else Color(0xFFC9C9CF),
                fontFamily = Vazir, fontSize = 14.sp,
                fontWeight = if (valueRed) FontWeight.Bold else FontWeight.Normal)
            Spacer(Modifier.width(5.dp))
            Icon(Icons.Filled.ChevronLeft, null, tint = Color(0xFF8E8E96),
                modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun SettingsSection(title: String) {
    Text(title, color = Color(0xFF8E8E96), fontFamily = Vazir,
        fontWeight = FontWeight.Bold, fontSize = 13.sp,
        modifier = Modifier.padding(top = 20.dp, bottom = 9.dp))
}

@Composable
private fun ChoiceDialog(title: String, options: List<Pair<String, String>>,
                         selected: String, onDismiss: () -> Unit,
                         onPick: (String) -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, containerColor = Color(0xFF141418),
        shape = RoundedCornerShape(20.dp),
        title = { Text(title, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (v, label) ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                        .background(if (v == selected) Color(0xFF2A0D10) else SettingsCard)
                        .border(1.dp, if (v == selected) Red else SettingsBorder, RoundedCornerShape(13.dp))
                        .clickable { onPick(v); onDismiss() }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (v == selected) Icon(Icons.Filled.CheckCircle, null,
                            tint = Red, modifier = Modifier.size(22.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) {
            Text("بستن", color = Silver, fontFamily = Vazir) } })
}

@Composable
fun MyFrameScreen(updateMsg: String?, checkUpdate: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(Account.isLoggedIn(ctx)) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var registerMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var profileName by remember { mutableStateOf(Account.name(ctx)) }
    var avatarBmp by remember { mutableStateOf(Account.avatarBitmap(ctx)) }

    fun runAuth() {
        if (busy) return
        busy = true; msg = null
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                if (registerMode) Account.register(ctx, username, password, displayName)
                else Account.login(ctx, username, password)
            }
            if (err != null) { msg = err; busy = false; return@launch }
            withContext(Dispatchers.IO) { Account.pullAndMerge(ctx) }
            loggedIn = true
            profileName = Account.name(ctx)
            avatarBmp = Account.avatarBitmap(ctx)
            msg = "خوش آمدی ${Account.name(ctx)}"
            busy = false
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; msg = null
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                val data = Account.avatarDataUrl(ctx, uri)
                if (data == null) "عکس خوانده نشد" else Account.uploadAvatar(ctx, data)
            }
            msg = err ?: "عکس پروفایل ذخیره شد"
            avatarBmp = Account.avatarBitmap(ctx)
            busy = false
        }
    }

    var defQuality by remember { mutableStateOf(Prefs.defaultQuality(ctx)) }
    var defSub by remember { mutableStateOf(Prefs.defaultSubtitle(ctx)) }
    var wifiOnly by remember { mutableStateOf(Prefs.wifiOnlyDownload(ctx)) }
    var cacheMb by remember { mutableStateOf(FrameCache.cacheSize(ctx) / 1048576) }
    var confirmClearCache by remember { mutableStateOf(false) }
    var confirmDeleteDownloads by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showSubDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showEditName by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 14.dp)) {
        // هدر مثل ماکاپ: «تنظیمات» راست، لوگوی فریم چپ
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.ChevronRight, null, tint = Color.White, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(4.dp))
            Text("تنظیمات", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 25.sp)
            Spacer(Modifier.weight(1f))
            Text("فریم", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Spacer(Modifier.width(7.dp))
            Text("F", color = Red, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 27.sp)
        }
        Spacer(Modifier.height(18.dp))

        if (!loggedIn) {
            // کارت پروفایل مهمان مثل ماکاپ
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SettingsCard)
                .border(1.dp, SettingsBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(58.dp).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFFFF2B35), Color(0xFF7A0D13)))),
                    contentAlignment = Alignment.Center) {
                    Text("F", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 30.sp)
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text("مهمان فریم", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("برای علاقه‌مندی و همگام‌سازی وارد شو", color = Color(0xFF9A9AA3),
                        fontFamily = Vazir, fontSize = 12.sp)
                }
                Icon(Icons.Filled.ChevronLeft, null, tint = Color(0xFF8E8E96),
                    modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { registerMode = false }, Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (!registerMode) Red else SettingsCard)) {
                    Text("ورود", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
                Button(onClick = { registerMode = true }, Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (registerMode) Red else SettingsCard)) {
                    Text("ثبت‌نام", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(12.dp))
            if (registerMode) {
                AccountField(displayName, { displayName = it }, "اسم نمایشی")
                Spacer(Modifier.height(10.dp))
            }
            AccountField(username, { username = it }, "نام کاربری (انگلیسی)", ltr = true)
            Spacer(Modifier.height(10.dp))
            AccountField(password, { password = it }, "رمز عبور", password = true)
            Spacer(Modifier.height(12.dp))
            Button(onClick = { runAuth() }, Modifier.fillMaxWidth().height(54.dp),
                enabled = !busy, shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White)
                else Text(if (registerMode) "ساختن حساب" else "ورود به حساب",
                    color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        } else {
            // کارت پروفایل مثل ماکاپ
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SettingsCard)
                .border(1.dp, SettingsBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(58.dp).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFFFF2B35), Color(0xFF7A0D13))))
                    .clickable { if (!busy) photoPicker.launch("image/*") },
                    contentAlignment = Alignment.Center) {
                    val b = avatarBmp
                    if (b != null) Image(b.asImageBitmap(), "عکس پروفایل",
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Text("F", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 30.sp)
                    Box(Modifier.align(Alignment.BottomEnd).size(21.dp).clip(CircleShape)
                        .background(Red).border(2.dp, SettingsCard, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.PhotoCamera, null, tint = Color.White, modifier = Modifier.size(12.dp))
                    }
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(Account.name(ctx).ifBlank { Account.username(ctx) }, color = Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("@${Account.username(ctx)}", color = Color(0xFF9A9AA3),
                        fontFamily = Vazir, fontSize = 13.sp)
                }
                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(IconTileBg)
                    .border(1.dp, Color(0xFF6E1A22), RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 4.dp)) {
                    Text("حساب من", color = Color(0xFFFF3B47), fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                Spacer(Modifier.width(7.dp))
                Icon(Icons.Filled.ChevronLeft, null, tint = Color(0xFF8E8E96),
                    modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(10.dp))
            SettingsRow(Icons.Filled.Edit, "ویرایش اسم نمایشی",
                "علاقه‌مندی‌ها: ${Library.favorites(ctx).size}  •  ادامه تماشا: ${Library.continueList(ctx).size}",
                onClick = { showEditName = true })
            Spacer(Modifier.height(10.dp))
            SettingsRow(Icons.Filled.Sync, "همگام‌سازی حساب",
                if (busy) "در حال انجام…" else "علاقه‌مندی و ادامه تماشا روی سرور ذخیره می‌شود",
                onClick = {
                    if (!busy) { busy = true; msg = null
                        scope.launch {
                            msg = withContext(Dispatchers.IO) { Account.pullAndMerge(ctx) }
                                ?: "همگام‌سازی انجام شد"
                            busy = false
                        } }
                })
        }

        msg?.let {
            Text(it, color = if (it.contains("شد") || it.contains("خوش")) Color(0xFF8FE388) else Color(0xFFFF8A8A),
                fontFamily = Vazir, modifier = Modifier.padding(top = 12.dp))
        }

        SettingsSection("پخش و دانلود")
        val qualityLabel = when (defQuality) {
            "480" -> "480p"; "720" -> "720p"; "1080" -> "1080p"; "2160" -> "4K"
            else -> "خودکار"
        }
        SettingsRow(Icons.Filled.Movie, "کیفیت پیش‌فرض پخش",
            if (defQuality == "1080") "1080p (Full HD)" else "کیفیت انتخابی برای پخش آنلاین",
            value = qualityLabel, valueRed = true,
            onClick = { showQualityDialog = true })
        Spacer(Modifier.height(10.dp))
        SettingsRow(Icons.Filled.Subtitles, "زیرنویس پیش‌فرض",
            when (defSub) { "en" -> "انگلیسی"; "off" -> "خاموش"; else -> "فارسی" },
            value = when (defSub) { "en" -> "انگلیسی"; "off" -> "خاموش"; else -> "فارسی" },
            onClick = { showSubDialog = true })
        Spacer(Modifier.height(10.dp))
        SettingsRow(Icons.Filled.Wifi, "دانلود فقط با وای‌فای",
            "در حالت فعال، دانلود فقط با وای‌فای انجام می‌شود",
            trailing = {
                Switch(checked = wifiOnly, onCheckedChange = {
                    wifiOnly = it; Prefs.set(ctx, "wifi_only", if (it) "1" else "0")
                }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White,
                    checkedTrackColor = Red, uncheckedThumbColor = Color.White,
                    uncheckedTrackColor = Color(0xFF3A3A42), uncheckedBorderColor = Color.Transparent))
            })

        SettingsSection("حافظه")
        SettingsRow(Icons.Filled.Download, "پاک کردن کش",
            "پوسترها و داده‌های موقت دوباره گرفته می‌شوند",
            value = "$cacheMb مگابایت",
            onClick = { confirmClearCache = true })
        Spacer(Modifier.height(10.dp))
        SettingsRow(Icons.Filled.Delete, "حذف فایل‌های دانلودشده",
            "همه فیلم‌ها و قسمت‌های دانلودشده حذف می‌شوند",
            value = "${Library.downloads(ctx).size} فایل",
            onClick = { confirmDeleteDownloads = true })

        SettingsSection("درباره و به‌روزرسانی")
        SettingsRow(Icons.Filled.Info, "درباره فریم", "نسخه ۳٫۸",
            onClick = { showAboutDialog = true })
        Spacer(Modifier.height(10.dp))
        SettingsRow(Icons.Filled.Refresh, "بررسی به‌روزرسانی",
            updateMsg ?: "آخرین بررسی: امروز",
            trailing = {
                Box(Modifier.size(9.dp).clip(CircleShape).background(Red))
                Spacer(Modifier.width(7.dp))
                Icon(Icons.Filled.ChevronLeft, null, tint = Color(0xFF8E8E96),
                    modifier = Modifier.size(22.dp))
            },
            onClick = checkUpdate)

        if (loggedIn) {
            Spacer(Modifier.height(10.dp))
            SettingsRow(Icons.Filled.Logout, "خروج از حساب", "از حساب کاربری خارج می‌شوی",
                onClick = {
                    Account.logout(ctx); loggedIn = false; avatarBmp = null
                    msg = "از حساب خارج شدی"
                })
        }
        Spacer(Modifier.height(22.dp))
    }

    if (showQualityDialog) ChoiceDialog("کیفیت پیش‌فرض پخش",
        listOf("auto" to "خودکار (بهترین)", "480" to "480p", "720" to "720p",
            "1080" to "1080p (Full HD)", "2160" to "4K"),
        defQuality, onDismiss = { showQualityDialog = false }) {
        defQuality = it; Prefs.set(ctx, "def_quality", it)
    }
    if (showSubDialog) ChoiceDialog("زیرنویس پیش‌فرض",
        listOf("fa" to "فارسی", "en" to "انگلیسی", "off" to "خاموش"),
        defSub, onDismiss = { showSubDialog = false }) {
        defSub = it; Prefs.set(ctx, "def_subtitle", it)
    }
    if (showEditName) {
        AlertDialog(onDismissRequest = { showEditName = false },
            containerColor = Color(0xFF141418), shape = RoundedCornerShape(20.dp),
            title = { Text("اسم نمایشی", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold) },
            text = { AccountField(profileName, { profileName = it }, "اسم نمایشی") },
            confirmButton = {
                Button(onClick = {
                    showEditName = false
                    if (!busy) { busy = true; msg = null
                        scope.launch {
                            msg = withContext(Dispatchers.IO) { Account.updateName(ctx, profileName) }
                                ?: "اسم ذخیره شد"
                            busy = false
                        } }
                }, colors = ButtonDefaults.buttonColors(containerColor = Red),
                    shape = RoundedCornerShape(12.dp)) {
                    Text("ذخیره", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { showEditName = false }) {
                Text("انصراف", color = Silver, fontFamily = Vazir) } })
    }
    if (showAboutDialog) {
        AlertDialog(onDismissRequest = { showAboutDialog = false },
            containerColor = Color(0xFF141418), shape = RoundedCornerShape(20.dp),
            title = { Text("درباره فریم", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold) },
            text = { Column {
                Text("فریم نسخه ۳٫۸", color = Silver, fontFamily = Vazir)
                Spacer(Modifier.height(6.dp))
                Text("کاتالوگ فیلم و سریال با پوستر و توضیحات، پخش مستقیم و تورنت و زیرنویس فارسی؛ همه امکانات رایگان است.",
                    color = Color.Gray, fontFamily = Vazir, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Text("منبع‌ها: کاتالوگ TMDB/YTS، منبع‌های داخلی پخش مستقیم و تورنت، زیرنویس OpenSubtitles.",
                    color = Color.Gray, fontFamily = Vazir, fontSize = 12.sp)
            } },
            confirmButton = {
                Button(onClick = { showAboutDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = Red),
                    shape = RoundedCornerShape(12.dp)) {
                    Text("باشه", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
            })
    }
    if (confirmClearCache) {
        AlertDialog(onDismissRequest = { confirmClearCache = false },
            containerColor = Color(0xFF141418), shape = RoundedCornerShape(20.dp),
            title = { Text("پاک کردن کش؟", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold) },
            text = { Text("پوسترها و داده‌های ذخیره‌شده پاک می‌شوند و دوباره گرفته می‌شوند. دانلودها و حساب کاربری دست نمی‌خورند.",
                color = Silver, fontFamily = Vazir) },
            confirmButton = {
                Button(onClick = {
                    confirmClearCache = false
                    scope.launch {
                        val freed = withContext(Dispatchers.IO) { FrameCache.clearAll(ctx) }
                        cacheMb = 0
                        msg = "کش پاک شد (${freed / 1048576} مگابایت آزاد شد)"
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Red),
                    shape = RoundedCornerShape(12.dp)) {
                    Text("پاک کن", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClearCache = false }) {
                Text("انصراف", color = Silver, fontFamily = Vazir) } })
    }
    if (confirmDeleteDownloads) {
        AlertDialog(onDismissRequest = { confirmDeleteDownloads = false },
            containerColor = Color(0xFF141418), shape = RoundedCornerShape(20.dp),
            title = { Text("حذف همه دانلودها؟", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold) },
            text = { Text("همه فیلم‌ها و قسمت‌های دانلودشده از گوشی حذف می‌شوند و قابل برگشت نیست.",
                color = Silver, fontFamily = Vazir) },
            confirmButton = {
                Button(onClick = {
                    confirmDeleteDownloads = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            Library.downloads(ctx).forEach { e ->
                                if (e.filePath.isNotBlank())
                                    runCatching { java.io.File(e.filePath).delete() }
                                Library.removeDownload(ctx, e)
                            }
                            runCatching { java.io.File(ctx.filesDir, "downloads")
                                .listFiles()?.forEach { it.delete() } }
                        }
                        msg = "همه دانلودها حذف شد"
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Red),
                    shape = RoundedCornerShape(12.dp)) {
                    Text("حذف کن", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteDownloads = false }) {
                Text("انصراف", color = Silver, fontFamily = Vazir) } })
    }
}
