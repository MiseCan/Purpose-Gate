package com.purposegate

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.BufferedSink
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class WebDavBackupConfig(
    val url: String, val user: String, val password: String
)

internal data class BackupProgress(val label: String, val fraction: Float? = null)

private const val BackupResultChannel = "purposegate_backup_result"

internal object PurposeCloudBackup {
    fun createChannel(context: Context) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.createNotificationChannel(android.app.NotificationChannel(
            BackupResultChannel, "云备份结果", android.app.NotificationManager.IMPORTANCE_DEFAULT
        ))
    }

    private const val WorkName = "purposegate-cloud-backup"
    private const val KeyAlias = "purposegate-backup-config"
    private val mutex = Mutex()
    private val operation = MutableStateFlow<BackupProgress?>(null)
    val progress = operation.asStateFlow()
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(45, TimeUnit.SECONDS).build()
    private val binary = "application/octet-stream".toMediaType()

    fun prefs(context: Context) = context.getSharedPreferences("purposegate_cloud_backup", Context.MODE_PRIVATE)

    private fun configKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KeyAlias, null) as? SecretKey)?.let { return it }
        check(create) { "请重新配置 WebDAV" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KeyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(text: String) = Base64.decode(text, Base64.NO_WRAP)

    fun configured(context: Context): Boolean = prefs(context).contains("config")

    fun config(context: Context): WebDavBackupConfig? {
        val value = prefs(context).getString("config", null) ?: return null
        val envelope = JSONObject(value)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, configKey(false), GCMParameterSpec(128, decode(envelope.getString("iv"))))
        val json = JSONObject(cipher.doFinal(decode(envelope.getString("data"))).toString(Charsets.UTF_8))
        return WebDavBackupConfig(json.getString("url"), json.getString("user"),
            json.getString("password"))
    }

    suspend fun configure(context: Context, config: WebDavBackupConfig) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val root = directory(config)
            val temp = root.newBuilder().addPathSegment("test-${UUID.randomUUID()}.tmp").build()
            val test = "PurposeGate".toByteArray()
            try {
                publish(config, temp, test.toRequestBody(binary))
                verify(config, temp, test)
            } finally {
                removeTemporaryFile(config, temp)
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, configKey(true))
            val json = JSONObject().put("url", config.url).put("user", config.user)
                .put("password", config.password)
            val envelope = JSONObject().put("iv", encode(cipher.iv))
                .put("data", encode(cipher.doFinal(json.toString().toByteArray())))
            val previous = runCatching { config(context) }.getOrNull()
            val editor = prefs(context).edit().putString("config", envelope.toString())
            if (previous != config) {
                editor.putBoolean("automatic", false).remove("last_https_backup").remove("error")
                WorkManager.getInstance(context).cancelUniqueWork(WorkName)
            }
            check(editor.commit())
        }
    }

    fun schedule(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("automatic", enabled).apply()
        val manager = WorkManager.getInstance(context)
        if (enabled) {
            val work = PeriodicWorkRequestBuilder<PurposeBackupWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            manager.enqueueUniquePeriodicWork(WorkName, ExistingPeriodicWorkPolicy.KEEP, work)
        } else manager.cancelUniqueWork(WorkName)
    }

    private suspend fun <T> runOperation(label: String, action: () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            operation.value = BackupProgress(label)
            try {
                action()
            } finally {
                operation.value = null
            }
        }
    }

    suspend fun upload(context: Context, automatic: Boolean = false): Boolean = runOperation("正在整理备份数据") {
        val settings = prefs(context)
        if (automatic && !settings.getBoolean("automatic", false)) return@runOperation false
        val config = config(context) ?: error("请先配置 WebDAV")
        val data = PurposeBackupData.capture(context)
        val bytes = data.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= BackupLimit) { "备份文件过大" }
        operation.value = BackupProgress("正在连接 WebDAV")
        val dir = directory(config)
        val target = dir.newBuilder().addPathSegment("backup.json").build()
        val upload = object : RequestBody() {
            override fun contentType() = binary
            override fun contentLength() = bytes.size.toLong()
            override fun writeTo(sink: BufferedSink) {
                var written = 0
                operation.value = BackupProgress("正在上传备份", 0f)
                while (written < bytes.size) {
                    val count = minOf(16_384, bytes.size - written)
                    sink.write(bytes, written, count)
                    sink.emitCompleteSegments()
                    written += count
                    operation.value = BackupProgress("正在上传备份", written.toFloat() / bytes.size)
                }
            }
        }
        publish(config, target, upload)
        operation.value = BackupProgress("正在校验云端备份")
        verify(config, target, bytes)
        settings.edit().putLong("last_https_backup", System.currentTimeMillis()).remove("error").apply()
        true
    }

    suspend fun download(context: Context): JSONObject = runOperation("正在连接 WebDAV") {
        val config = config(context) ?: error("请先配置 WebDAV")
        val target = directory(config).newBuilder().addPathSegment("backup.json").build()
        operation.value = BackupProgress("正在下载备份")
        val bytes = request(config, "GET", target, allowed = setOf(200)).use {
            val body = it.body ?: error("云端备份为空")
            val size = body.contentLength().takeIf { length -> length > 0 }
            body.byteStream().readBackupBytes { count ->
                operation.value = BackupProgress("正在下载备份", size?.let { length ->
                    (count.toFloat() / length).coerceIn(0f, 1f)
                })
            }
        }
        operation.value = BackupProgress("正在校验备份")
        PurposeBackupData.parse(bytes)
    }

    suspend fun clear(context: Context) = runOperation("正在清空云端备份") {
        val config = config(context) ?: error("请先配置 WebDAV")
        schedule(context, false)
        val dir = directory(config)
        for (file in listOf("backup.json", "backup-v1.json")) {
            val target = dir.newBuilder().addPathSegment(file).build()
            request(config, "DELETE", target, allowed = setOf(200, 202, 204, 404)).close()
        }
        prefs(context).edit().remove("last_https_backup").remove("error").apply()
    }

    private fun directory(config: WebDavBackupConfig): HttpUrl {
        val base = config.url.toHttpUrlOrNull()
        require(base != null && base.isHttps && base.username.isEmpty() && base.password.isEmpty()
            && base.query == null && base.fragment == null) { "请输入 HTTPS WebDAV 地址" }
        val builder = base.newBuilder()
        if (base.pathSegments.lastOrNull().isNullOrEmpty()) builder.removePathSegment(base.pathSegments.lastIndex)
        val dir = builder.addPathSegment("PurposeGate").build()
        val forms = listOf(dir, dir.newBuilder().addPathSegment("").build())
        val directoryStatuses = setOf(200, 201, 204, 301, 302, 307, 308, 403, 404, 405, 409)
        for (form in forms) {
            if (isCollection(config, form)) return dir
        }
        for (form in forms) {
            val created = request(config, "MKCOL", form, allowed = directoryStatuses).use { response ->
                response.code in setOf(200, 201, 204)
            }
            if (created || isCollection(config, form)) return dir
        }
        if (base.host == "dav.jianguoyun.com" && dir.encodedPath.trimEnd('/') == "/dav/PurposeGate") {
            error("无法在坚果云创建备份目录。请在坚果云文件列表顶层新建 PurposeGate 文件夹后重试。")
        }
        error("无法建立或访问 PurposeGate 目录，请检查服务器地址对应的目录和写入权限。")
    }

    private fun isCollection(config: WebDavBackupConfig, url: HttpUrl): Boolean {
        val query = """<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        return request(config, "PROPFIND", url, query.toRequestBody("application/xml".toMediaType()),
            headers = mapOf("Depth" to "0"),
            allowed = setOf(207, 301, 302, 307, 308, 403, 404, 405, 409, 501)).use { response ->
            if (response.code != 207) return@use false
            val input = response.body?.byteStream() ?: return@use false
            val parser = android.util.Xml.newPullParser()
            parser.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(input.readBackupBytes().inputStream(), null)
            while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG &&
                    parser.name == "collection" && parser.namespace == "DAV:") return@use true
            }
            false
        }
    }

    private fun publish(config: WebDavBackupConfig, target: HttpUrl, body: RequestBody) {
        if (target.host == "dav.jianguoyun.com") {
            request(config, "PUT", target, body, allowed = setOf(200, 201, 204)).close()
            return
        }
        val staging = target.newBuilder().setPathSegment(target.pathSegments.lastIndex, "${UUID.randomUUID()}.tmp").build()
        try {
            request(config, "PUT", staging, body, allowed = setOf(200, 201, 204)).close()
            request(config, "MOVE", staging, headers = mapOf("Destination" to target.toString(), "Overwrite" to "T"),
                allowed = setOf(200, 201, 204)).close()
        } catch (failure: Exception) {
            removeTemporaryFile(config, staging)
            throw failure
        }
    }

    private fun verify(config: WebDavBackupConfig, target: HttpUrl, expected: ByteArray) {
        request(config, "GET", target, allowed = setOf(200)).use {
            check(it.body?.byteStream()?.readBackupBytes()?.contentEquals(expected) == true) { "WebDAV 读写校验失败" }
        }
    }

    private fun removeTemporaryFile(config: WebDavBackupConfig, file: HttpUrl) {
        runCatching { request(config, "DELETE", file, allowed = setOf(200, 202, 204, 404)).close() }
    }

    private fun request(
        config: WebDavBackupConfig, method: String, url: HttpUrl, body: RequestBody? = null,
        headers: Map<String, String> = emptyMap(), allowed: Set<Int>
    ): okhttp3.Response {
        val builder = Request.Builder().url(url).method(method, body)
            .header("Authorization", Credentials.basic(config.user, config.password, Charsets.UTF_8))
        headers.forEach { (key, value) -> builder.header(key, value) }
        val response = client.newCall(builder.build()).execute()
        if (response.code !in allowed) {
            val code = response.code
            response.close()
            error(when (code) {
                401, 403 -> "WebDAV 拒绝访问，请检查账号和应用密码"
                404 -> "找不到备份或 WebDAV 目录"
                409 -> "WebDAV $method 失败（HTTP 409），请检查备份目录是否存在并可写"
                else -> "WebDAV $method 请求失败（HTTP $code）"
            })
        }
        return response
    }

}

class PurposeBackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        if (PurposeCloudBackup.upload(applicationContext, automatic = true)) {
            notifyResult(true)
        }
        Result.success()
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        if (runAttemptCount < 3) Result.retry() else {
            PurposeCloudBackup.prefs(applicationContext).edit().putString("error", "上次自动备份失败").apply()
            notifyResult(false)
            Result.failure()
        }
    }

    private fun notifyResult(success: Boolean) {
        val context = applicationContext
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val launch = android.app.PendingIntent.getActivity(context, 0,
            android.content.Intent(context, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        val notification = android.app.Notification.Builder(context, BackupResultChannel)
            .setSmallIcon(R.drawable.ic_purposegate)
            .setContentTitle(if (success) "今日云备份成功" else "今日云备份失败")
            .setContentText(if (success) "已更新 WebDAV 备份" else "可在「云同步与本地备份」查看状态并重试")
            .setContentIntent(launch)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify("purposegate-backup", 1, notification) }
    }
}
