package com.purposegate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.util.LruCache
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.math.BigDecimal
import java.security.MessageDigest
import java.text.Normalizer
import java.util.UUID
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

internal enum class LedgerDirection(val label: String) { INCOME("收入"), EXPENSE("支出") }

internal enum class LedgerExpensePurpose(val label: String) {
    MEAL("正餐"),
    DRINK("小食"),
    TRANSPORT("交通"),
    LIVING("生活"),
    STUDY("学业"),
    ENTERTAINMENT("娱乐"),
    LODGING("住宿")
}

internal data class LedgerSource(
    val app: String, val event: String, val reference: String?, val label: String? = null,
    val amount: BigDecimal? = null, val at: Long? = null, val bank: String? = null,
    val card: String? = null, val merchant: String? = null, val channel: String? = null,
    val order: String? = null, val originalReference: String? = null, val notificationKey: String? = null,
    val refundReference: String? = null,
    val platform: String? = null,
    val notificationText: String? = null
)
internal data class LedgerEntry(
    val id: String,
    val at: Long,
    val amount: BigDecimal?,
    val currency: String,
    val direction: LedgerDirection?,
    val merchant: String?,
    val card: String?,
    val sources: List<LedgerSource>,
    val reviewIds: List<String> = emptyList(),
    val uncertain: Boolean = false,
    val ignored: Boolean = false,
    val refund: Boolean = false,
    val linkedId: String? = null,
    val legacyExcluded: Boolean = false,
    val corrected: Boolean = false,
    val bank: String? = null,
    val platform: String? = null,
    val accountOverride: String? = null,
    val transferCandidates: List<String> = emptyList(),
    val ambiguousAmount: Boolean = false,
    val platformCandidates: List<String> = emptyList(),
    val platformApp: String? = null,
    val accountApp: String? = null,
    val expensePurpose: LedgerExpensePurpose? = null,
) {
    val needsReview get() = !ignored && !legacyExcluded && (uncertain || transferCandidates.isNotEmpty() || reviewIds.isNotEmpty() || amount == null || direction == null)
    val canSetPlatform get() = !needsReview && !ignored
    fun recentPlatformCandidates(now: Long = System.currentTimeMillis()): List<String> =
        platformCandidates.takeIf { now < at + 24 * 60 * 60_000L }.orEmpty()

    val shouldChoosePlatform get() =
        canSetPlatform && platform == null && recentPlatformCandidates().size > 1

    fun reviewReason(): String? {
        if (!needsReview) return null
        return buildList {
            if (transferCandidates.isNotEmpty()) add("有多笔可能的账户内变动")
            if (reviewIds.isNotEmpty()) add("可能与已有交易重复")
            if (amount == null) add(if (ambiguousAmount) "通知里有多个不同的金额" else "未识别到明确金额")
            if (direction == null) add("收支方向不明确")
            if (isEmpty()) add("通知内容不足以确认交易已完成")
        }.joinToString(" · ")
    }

    fun amountLabel(): String = amount?.let {
        (if (currency == LedgerCurrency) "¥" else "$currency ") + it.toPlainString()
    } ?: "金额待确认"
}

private const val LedgerTransferWindowMs = 60_000L
internal val LedgerMergeSeconds = listOf(30, 60, 90, 120)
internal const val LedgerMergeSecondsKey = "merge_seconds"
internal const val LedgerPlatformPresetsKey = "platform_presets"

internal fun ledgerMergeSeconds(context: Context): Int =
    PurposeGateStore.ledgerPrefs(context).getInt(LedgerMergeSecondsKey, 60)
        .takeIf { it in LedgerMergeSeconds } ?: 60

internal fun ledgerPlatformPresets(context: Context): Set<String> =
    PurposeGateStore.ledgerPrefs(context).getStringSet(LedgerPlatformPresetsKey, PlatformApps.keys).orEmpty()

internal fun setLedgerPlatformPresets(context: Context, packages: Set<String>) = synchronized(PurposeGateStore) {
    PurposeGateStore.ledgerPrefs(context).edit()
        .putStringSet(LedgerPlatformPresetsKey, installedLedgerPlatforms(context, packages)).apply()
}

internal fun pruneLedgerPlatformPresets(context: Context, removedPackage: String? = null) =
    synchronized(PurposeGateStore) {
        val prefs = PurposeGateStore.ledgerPrefs(context)
        val saved = prefs.getStringSet(LedgerPlatformPresetsKey, null)
            ?: PlatformApps.keys.takeIf { removedPackage != null && removedPackage in it }
            ?: return@synchronized
        if (removedPackage != null && removedPackage !in saved) return@synchronized
        val available = installedLedgerPlatforms(context, saved)
        if (available != saved) prefs.edit().putStringSet(LedgerPlatformPresetsKey, available).apply()
    }

private fun installedLedgerPlatforms(context: Context, packages: Set<String>): Set<String> {
    val packageManager = context.packageManager
    val flags = PackageManager.ApplicationInfoFlags.of(0)
    return packages.filterTo(mutableSetOf()) { pkg ->
        try {
            packageManager.getApplicationInfo(pkg, flags)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}

class LedgerPlatformPackageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> pruneLedgerPlatformPresets(context)
            Intent.ACTION_PACKAGE_FULLY_REMOVED -> intent.data?.schemeSpecificPart?.let { pkg ->
                pruneLedgerPlatformPresets(context, removedPackage = pkg)
            }
        }
    }
}

private const val RefundMatchWindowMs = 30 * 24 * 60 * 60_000L
private val LedgerTransferTolerance = BigDecimal("0.03")
private val LedgerReviewTolerance = BigDecimal("0.05")
private const val LedgerChannel = "notification_ledger_receipts"
internal const val LedgerReviewAction = "com.purposegate.REVIEW_LEDGER"
internal const val LedgerReviewId = "ledger_review_id"
internal const val LedgerCurrency = "CNY"
private val IncomeAmountWords = setOf(
    "收入", "入账", "到账", "已到账", "进账", "收款", "已收款", "收款成功", "收款到账",
    "收到款项", "收到一笔款项", "款项已入账", "入账成功", "交易入账",
    "转入", "转入到账", "转入成功", "收到转账", "汇入", "收到汇款", "存入", "存款入账", "现金存入",
    "原路退回", "退还款项", "款项退回", "退款", "退款到账", "退款成功", "退回", "返还", "返款", "返现", "返利", "退税", "报销到账", "赔付到账",
    "工资到账", "薪资入账", "奖金到账", "补贴到账", "津贴到账", "佣金到账", "结息",
    "利息入账", "分红到账", "收益到账", "红包到账", "收到红包",
    "收入金额", "入账金额", "到账金额", "收款金额", "退款金额", "转入金额", "存入金额"
)
private val ExpenseAmountWords = setOf(
    "支出", "已支出", "消费", "刷卡消费", "消费成功", "消费提醒", "消费通知", "交易支出",
    "支付", "已支付", "支付成功", "付款", "已付款", "付款成功", "实付", "实付金额", "已付", "花费",
    "扣款", "扣款成功", "已扣款", "自动扣款", "代扣", "划扣", "扣缴", "缴费成功", "续费扣款", "订阅扣费",
    "转出", "转出成功", "汇出", "汇款成功", "付款转账", "取现", "现金支取", "ATM 取款", "红包已发出",
    "支出金额", "消费金额", "支付金额", "付款金额", "扣款金额", "转出金额", "取现金额"
)
private fun directionPattern(words: Set<String>) =
    Regex(words.joinToString("|", transform = Regex::escape), RegexOption.IGNORE_CASE)

private val IncomeHint = directionPattern(IncomeAmountWords)
private val ExpenseHint = directionPattern(ExpenseAmountWords)
private const val CurrencyPrefix = """CNY|RMB|人民币|¥|USD|US\$|HKD|HK\$|EUR|€|JPY|GBP|£|SGD|CAD|AUD|KRW|₩|\$"""
private const val CurrencySuffix = """美元|港元|欧元|日元|新加坡元|加元|澳元|韩元|元"""
private val CurrencyAmount = Regex(
    """(?<![\d.,-])(?:($CurrencyPrefix)\s*:?\s*)?([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(\.[0-9]{1,2})?(?![\d.]|,[0-9])(?:\s*($CurrencySuffix))?""",
    RegexOption.IGNORE_CASE
)
private val IgnoreNotification = Regex("支付失败|交易失败|扣款失败|收款失败|未支付|未结算|未入账|未扣款|扣款未成功|支付提醒|还款提醒|待支付|支付取消|交易取消|预计到账|预计入账|即将到账|可获返现|可享返现|验证码")
private val TransactionClauses = Regex("""[；;。]|(?<!\d),(?=\S)|,(?!\d)""")
private val NonTransactionAmount = Regex("余额|额度|手续费")
private val Reference = Regex("""(?:交易流水号|交易单号|支付单号|流水号)\s*[:：]?\s*([A-Za-z0-9_-]{8,64})""")
private val Merchant = Regex("""(?:商户名称|商户|收款方|付款方)\s*[:：]\s*([^\n，,；;。]{2,48})""")
private val CardSuffix = Regex("""尾号\s*[:：]?\s*([0-9]{4})(?![0-9])""")

private val RefundNotice = Regex("退款|原路退回|退还款项|款项退回|退款金额")
private val PendingRefund = Regex("申请退款|退款申请|退款处理中|退款失败|待退款|预计退款|退款审核|退款受理|退款将")
private val BankName = Regex("(?:中国工商|中国农业|中国建设|中国邮政储蓄|邮政储蓄|工商|农业|建设|招商|交通|中信|民生|光大|兴业|浦发|平安|华夏|广发|北京|上海|南京|江苏|宁波|杭州|浙商|渤海|恒丰)银行|中国银行")
private val MaskedCard = Regex("""(?:信用卡|储蓄卡|借记卡|银行卡|账户)\s*[*＊]+\s*([0-9]{4})(?![0-9])|(?:末四位|后四位)\s*:?\s*([0-9]{4})(?![0-9])""")
private val NamedCounterparty = Regex("""(?:支付给|付款给|收款方|付款方|商户名称|商户|来自)\s*:?\s*([^\n,。;<>]{2,40}?)(?=\s*(?:支付|付款|扣款|金额|[\n,。;<>]|$))""")
private val PaymentRecipient = Regex("""向([^\n,。;<>]{2,40}?)\s*(?:支付|付款|转账)""")
private val RefundReference = Regex("""(?:退款单号|退款流水号)\s*:?\s*([A-Za-z0-9_-]{6,64})""")
private val PaymentChannel = Regex("微信支付|支付宝|云闪付|银联|银行卡")
private val PlatformName = Regex("哈啰出行|美团外卖|美团|大众点评|饿了么|淘宝|天猫|京东|拼多多|闲鱼|抖音商城|滴滴出行|携程|飞猪")
private val WalletName = Regex("支付宝余额|余额宝|微信零钱通|微信零钱|零钱通|微信支付|支付宝|云闪付")
private val PlatformApps = mapOf(
    "com.sankuai.meituan" to "美团", "com.sankuai.meituan.takeoutnew" to "美团外卖",
    "com.jingyao.easybike" to "哈啰出行", "com.dianping.v1" to "大众点评", "me.ele" to "饿了么", "com.taobao.taobao" to "淘宝",
    "com.jingdong.app.mall" to "京东", "com.xunmeng.pinduoduo" to "拼多多",
    "com.taobao.idlefish" to "闲鱼", "ctrip.android.view" to "携程"
)
private val AccountApps = mapOf(
    "com.icbc" to "工商银行", "com.eg.android.AlipayGphone" to "支付宝",
    "com.tencent.mm" to "微信", "com.unionpay" to "云闪付"
)

private fun detectedBank(text: String): String? =
    BankName.find(text)?.value ?: "工商银行".takeIf { "工行" in text || "工银" in text }

private fun isLedgerBankApp(app: String, label: String): Boolean =
    AccountApps[app]?.endsWith("银行") == true || "银行" in label || detectedBank(label) != null

internal fun isLedgerAccountApp(app: String, label: String): Boolean =
    app in AccountApps || isLedgerBankApp(app, label)

internal fun LedgerSource.isBankNotificationSource(context: Context): Boolean =
    isLedgerBankApp(app, label ?: context.appDisplayName(app))

internal fun LedgerEntry.accountAppCandidates(context: Context): List<String> {
    val bankSources = sources.filter { it.isBankNotificationSource(context) }.map { it.app }
    val walletSources = sources.map { it.app }.filter { it in AccountApps }
    val identifiedApp = AccountApps.entries.firstOrNull { it.value == accountName() }?.key
    return (bankSources + listOfNotNull(identifiedApp) + walletSources).distinct()
}

internal fun LedgerEntry.displayAccountApp(context: Context): String? =
    accountApp ?: accountAppCandidates(context).firstOrNull()

private fun accountDisplay(name: String?, tail: String?): String? =
    listOfNotNull(name, tail?.let { "尾号 $it" }).joinToString(" · ").ifEmpty { null }

internal fun LedgerSource.platformLabel(): String? =
    platform ?: PlatformApps[app] ?: label?.let { PlatformName.find(it)?.value }

private fun LedgerSource.bankLabel(): String? =
    bank ?: label?.let(::detectedBank) ?: AccountApps[app]?.takeIf { it.endsWith("银行") }

private fun LedgerSource.walletLabel(): String? =
    channel?.takeIf { it != "银行卡" && it != "银联" }
        ?: AccountApps[app]?.takeUnless { it.endsWith("银行") }

internal fun LedgerSource.accountLabel(): String? =
    accountDisplay(bankLabel() ?: walletLabel(), card)

internal fun LedgerEntry.platformLabel(): String? =
    platform ?: if (platformCandidates.isEmpty()) sources.firstNotNullOfOrNull { it.platformLabel() } else null

internal fun LedgerEntry.accountName(): String? =
    bank ?: sources.firstNotNullOfOrNull { it.bankLabel() } ?: sources.firstNotNullOfOrNull { it.walletLabel() }

internal fun LedgerEntry.accountLabel(): String? =
    accountOverride ?: accountDisplay(accountName(), card ?: sources.firstNotNullOfOrNull { it.card })

private val OrderNumber = Regex("""(?:订单号|订单编号)\s*:?\s*([A-Za-z0-9_-]{6,64})""")
private val OriginalReference = Regex("""原(?:支付单号|交易单号|交易流水号|订单号)\s*:?\s*([A-Za-z0-9_-]{6,64})""")

internal fun normalizedAmount(text: String): BigDecimal? =
    text.trim().replace(",", "").toBigDecimalOrNull()
        ?.takeIf { it.signum() > 0 && it.scale() in 0..2 && it.precision() + 2 - it.scale() <= 16 }
        ?.setScale(2)

private fun isYuanMarker(marker: String): Boolean =
    marker.uppercase() in setOf("", "CNY", "RMB", "人民币", "¥", "元")

private fun parseLedgerNotification(
    text: String, key: String, source: String, at: Long, platformCandidates: (Boolean) -> List<String>, sourceLabel: () -> String
): LedgerEntry? {
    val content = Normalizer.normalize(text, Normalizer.Form.NFKC)
    if ('元' !in content && '¥' !in content) return null
    if (IgnoreNotification.containsMatchIn(content)) return null
    val refund = RefundNotice.containsMatchIn(content)
    if (refund && PendingRefund.containsMatchIn(content)) return null
    val originalReference = OriginalReference.find(content)?.groupValues?.get(1)
    val reference = Reference.findAll(content).firstOrNull {
        it.range.first == 0 || content[it.range.first - 1] != '原'
    }?.groupValues?.get(1)
    val merchant = (Merchant.find(content) ?: NamedCounterparty.find(content) ?: PaymentRecipient.find(content))?.groupValues?.get(1)?.trim()
    val card = CardSuffix.find(content)?.groupValues?.get(1)
        ?: MaskedCard.find(content)?.groupValues?.drop(1)?.firstOrNull(String::isNotEmpty)
    val income = IncomeHint.containsMatchIn(content)
    val expense = ExpenseHint.containsMatchIn(content)
    val direction = when {
        refund -> LedgerDirection.INCOME
        income && !expense -> LedgerDirection.INCOME
        expense && !income -> LedgerDirection.EXPENSE
        else -> null
    }
    val transactionText = content.lineSequence().flatMap { TransactionClauses.splitToSequence(it) }
        .map { clause -> clause.substring(0, NonTransactionAmount.find(clause)?.range?.first ?: clause.length) }
        .joinToString("\n")
    val candidates = CurrencyAmount.findAll(transactionText).mapNotNull { match ->
        val (prefix, whole, fraction, suffix) = match.destructured
        if (!isYuanMarker(prefix) || (suffix != "元" && !(prefix == "¥" && suffix.isEmpty()))) {
            return@mapNotNull null
        }
        normalizedAmount(whole + fraction)
    }.distinct().toList()
    if (candidates.isEmpty()) return null
    val amount = candidates.singleOrNull()

    val originLabel = sourceLabel()
    val platform = PlatformName.find(content)?.value
    val candidatesForPlatform = if (platform == null) platformCandidates(amount != null && direction != null) else emptyList()
    val bank = detectedBank(content) ?: detectedBank(originLabel)
        ?: AccountApps[source]?.takeIf { it.endsWith("银行") }
    val channel = WalletName.find(content)?.value ?: PaymentChannel.find(content)?.value
    val digest = MessageDigest.getInstance("SHA-256")
        .digest((key + "\n" + content).toByteArray(Charsets.UTF_8)).toHexString()
    return LedgerEntry(
        id = UUID.randomUUID().toString(),
        at = at,
        amount = amount,
        currency = LedgerCurrency,
        direction = direction,
        merchant = merchant,
        card = card,
        sources = listOf(LedgerSource(source, digest, reference, originLabel, amount, at,
            bank, card, merchant, channel,
            OrderNumber.find(content)?.groupValues?.get(1), originalReference, key,
            RefundReference.find(content)?.groupValues?.get(1), platform, text)),
        refund = refund,
        bank = bank,
        platform = platform,
        platformCandidates = candidatesForPlatform,
        ambiguousAmount = candidates.size > 1,
        uncertain = amount == null || direction == null
    )
}


private const val ExcludedAppsKey = "excluded_apps"
internal const val LedgerExcludedContentKey = "excluded_content"

internal fun PurposeGateStore.excludedLedgerContent(context: Context): Set<String> =
    ledgerPrefs(context).getStringSet(LedgerExcludedContentKey, emptySet()).orEmpty()

internal fun PurposeGateStore.setExcludedLedgerContent(context: Context, text: String) {
    val phrases = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toSet()
    ledgerPrefs(context).edit().putStringSet(LedgerExcludedContentKey, phrases).apply()
}

internal fun PurposeGateStore.excludedLedgerApps(context: Context): Set<String> =
    ledgerPrefs(context).getStringSet(ExcludedAppsKey, emptySet()).orEmpty().toSet()

private fun PurposeGateStore.isLedgerAppExcluded(context: Context, app: String): Boolean =
    app in ledgerPrefs(context).getStringSet(ExcludedAppsKey, emptySet()).orEmpty()

internal fun PurposeGateStore.excludeLedgerApp(context: Context, app: String, excluded: Boolean) = synchronized(this) {
    val apps = excludedLedgerApps(context)
    ledgerPrefs(context).edit().putStringSet(ExcludedAppsKey, if (excluded) apps + app else apps - app).apply()
}

private fun JSONObject.stringOrNull(key: String): String? = optString(key).takeIf { it.isNotEmpty() && it != "null" }

private data class LedgerSnapshot(
    val prefs: android.content.SharedPreferences,
    val revision: Long,
    val entries: List<LedgerEntry>
)
private var ledgerSnapshot: LedgerSnapshot? = null

internal fun PurposeGateStore.ledgerEntries(context: Context): List<LedgerEntry> = synchronized(this) {
    val prefs = ledgerPrefs(context)
    val revision = prefs.getLong(HistoryRows.Kind.LEDGER.revisionKey, 0L)
    ledgerSnapshot?.takeIf { it.prefs === prefs && it.revision == revision }?.let { return it.entries }
    val list = HistoryRows.rows(context, HistoryRows.Kind.LEDGER)
    val entries = List(list.length()) { index ->
        val row = list.getJSONObject(index)
        val sources = row.getJSONArray("sources")
        val review = row.getJSONArray("review")
        LedgerEntry(
            row.getString("id"), row.getLong("at"), row.stringOrNull("amount")?.toBigDecimalOrNull(),
            row.optString("currency", LedgerCurrency), row.stringOrNull("direction")?.let { stored -> LedgerDirection.entries.firstOrNull { it.name == stored } },
            row.stringOrNull("merchant"), row.stringOrNull("card"),
            List(sources.length()) { i ->
                val source = sources.getJSONObject(i)
                LedgerSource(source.getString("app"), source.getString("event"), source.stringOrNull("reference"),
                    source.stringOrNull("label"), source.stringOrNull("amount")?.toBigDecimalOrNull(),
                    source.optLong("at").takeIf { it > 0 }, source.stringOrNull("bank"), source.stringOrNull("card"),
                    source.stringOrNull("merchant"), source.stringOrNull("channel"), source.stringOrNull("order"),
                    source.stringOrNull("originalReference"), source.stringOrNull("notificationKey"),
                    source.stringOrNull("refundReference"), source.stringOrNull("platform"),
                    source.stringOrNull("notificationText"))
            },
            List(review.length(), review::getString),
            row.optBoolean("uncertain"),
            row.optBoolean("ignored"), row.optBoolean("refund"), row.stringOrNull("linkedId"),
            row.optBoolean("legacyExcluded") || row.optString("direction") == "TRANSFER", row.optBoolean("corrected"), row.stringOrNull("bank"),
            row.stringOrNull("platform"), row.stringOrNull("accountOverride"),
            row.optJSONArray("transferCandidates")?.let { choices ->
                List(choices.length(), choices::getString)
            }.orEmpty(), row.optBoolean("ambiguousAmount"),
            row.optJSONArray("platformCandidates")?.let { choices -> List(choices.length(), choices::getString) }.orEmpty(),
            row.stringOrNull("platformApp"), row.stringOrNull("accountApp"),
            row.stringOrNull("expensePurpose")?.let { stored ->
                LedgerExpensePurpose.entries.firstOrNull { it.name == stored }
            }
        )
    }
    ledgerSnapshot = LedgerSnapshot(prefs, revision, entries)
    entries
}

private fun PurposeGateStore.writeLedger(context: Context, entries: List<LedgerEntry>): Boolean {
    val previous = ledgerEntries(context).associateBy(LedgerEntry::id)
    val currentIds = entries.mapTo(HashSet(), LedgerEntry::id)
    val changed = entries.filter { previous[it.id] != it }.map(::encodeLedgerEntry)
    return runCatching {
        HistoryRows.updateLedger(context, previous.keys - currentIds, changed)
        val prefs = ledgerPrefs(context)
        ledgerSnapshot = LedgerSnapshot(prefs, prefs.getLong(HistoryRows.Kind.LEDGER.revisionKey, 0L), entries)
    }.onFailure { android.util.Log.e("PurposeGateLedger", "Unable to save ledger history", it) }.isSuccess
}

private fun encodeLedgerEntry(entry: LedgerEntry): JSONObject {
    val sources = JSONArray()
    entry.sources.forEach { source ->
        sources.put(JSONObject().put("app", source.app).put("event", source.event)
            .put("reference", source.reference).put("label", source.label)
            .put("amount", source.amount?.toPlainString()).put("at", source.at)
            .put("bank", source.bank).put("card", source.card).put("merchant", source.merchant)
            .put("channel", source.channel).put("order", source.order)
            .put("originalReference", source.originalReference).put("notificationKey", source.notificationKey)
            .put("refundReference", source.refundReference).put("platform", source.platform)
            .put("notificationText", source.notificationText))
    }
    return JSONObject().put("id", entry.id).put("at", entry.at).put("amount", entry.amount?.toPlainString())
        .put("currency", entry.currency).put("direction", entry.direction?.name)
        .put("merchant", entry.merchant).put("card", entry.card)
        .put("sources", sources).put("review", JSONArray(entry.reviewIds))
        .put("uncertain", entry.uncertain).put("ignored", entry.ignored)
        .put("refund", entry.refund).put("linkedId", entry.linkedId)
        .put("legacyExcluded", entry.legacyExcluded).put("corrected", entry.corrected)
        .put("bank", entry.bank).put("platform", entry.platform).put("accountOverride", entry.accountOverride)
        .put("transferCandidates", JSONArray(entry.transferCandidates))
        .put("ambiguousAmount", entry.ambiguousAmount)
        .put("platformCandidates", JSONArray(entry.platformCandidates)).put("platformApp", entry.platformApp)
        .put("accountApp", entry.accountApp).put("expensePurpose", entry.expensePurpose?.name)
}

private fun LedgerEntry.merge(other: LedgerEntry): LedgerEntry = copy(
    merchant = merchant ?: other.merchant,
    card = card ?: other.card,
    bank = bank ?: other.bank,
    accountApp = accountApp ?: other.accountApp,
    accountOverride = accountOverride ?: other.accountOverride,
    platform = platform ?: other.platform,
    platformApp = if (platform != null) platformApp else other.platformApp,
    platformCandidates = (platformCandidates + other.platformCandidates).distinct(),
    expensePurpose = if (direction == LedgerDirection.EXPENSE) expensePurpose ?: other.expensePurpose else null,
    sources = (sources + other.sources).distinct()
)

private data class RefundAccount(val name: String, val tail: String?)

private fun LedgerEntry.refundAccount(): RefundAccount? {
    val override = accountOverride?.trim()?.takeIf(String::isNotEmpty)
    val tailMatch = override?.let(CardSuffix::find)
    val name = if (override != null) {
        override.substring(0, tailMatch?.range?.first ?: override.length)
            .trimEnd { it.isWhitespace() || it in "·-，," }
    } else accountName()?.trim().orEmpty()
    val tail = if (override != null) tailMatch?.groupValues?.get(1)
        else card ?: sources.firstNotNullOfOrNull { it.card }
    val normalizedName = when {
        name == "微信支付" -> "微信"
        name.startsWith("中国") && name.endsWith("银行") && name != "中国银行" -> name.removePrefix("中国")
        else -> name
    }
    if (normalizedName.isBlank() || normalizedName in setOf("银行卡", "银联", "未知账户") ||
        (normalizedName.endsWith("银行") && tail == null)) return null
    return RefundAccount(normalizedName, tail)
}

internal fun LedgerEntry.canLinkTo(other: LedgerEntry): Boolean {
    val currentAmount = amount ?: return false
    val candidateAmount = other.amount ?: return false
    if (id == other.id || legacyExcluded || other.legacyExcluded || other.ignored ||
        other.needsReview || other.refund || other.currency != currency) return false
    return if (refund) {
        val account = refundAccount() ?: return false
        other.direction == LedgerDirection.EXPENSE && at - other.at in 0L..RefundMatchWindowMs &&
            candidateAmount.compareTo(currentAmount) == 0 && account == other.refundAccount()
    } else {
        direction != null && other.direction != null && direction != other.direction &&
            within(currentAmount, candidateAmount, LedgerTransferTolerance)
    }
}

private fun within(first: BigDecimal, second: BigDecimal, tolerance: BigDecimal): Boolean =
    (first - second).abs() <= minOf(first, second) * tolerance

private fun LedgerEntry.canMerge(other: LedgerEntry, windowMs: Long): Boolean {
    if (amount == null || other.amount == null || other.ignored || other.needsReview ||
        other.sources.any { it.event.startsWith("manual:") } ||
        other.currency != currency ||
        other.direction != direction) return false
    if (other.refund != refund) {
        val refundEntry = if (refund) this else other
        val incomeEntry = if (refund) other else this
        val inferredRefund = refundEntry.linkedId != null && refundEntry.sources.none { source ->
            source.notificationText?.let(RefundNotice::containsMatchIn) == true
        }
        if (!inferredRefund || refundEntry.amount?.compareTo(incomeEntry.amount) != 0 ||
            refundEntry.refundAccount()?.let { it == incomeEntry.refundAccount() } != true) return false
    }
    val amounts = (sources + other.sources).mapNotNull { it.amount } + listOfNotNull(amount, other.amount)
    val times = (sources + other.sources).mapNotNull { it.at } + listOf(at, other.at)
    return amounts.isNotEmpty() && times.max() - times.min() <= windowMs &&
        within(amounts.min(), amounts.max(), LedgerReviewTolerance)
}

internal fun LedgerEntry.possibleRefundMatches(rows: List<LedgerEntry>): List<LedgerEntry> {
    if (ignored || needsReview || linkedId != null || (!refund && direction != LedgerDirection.INCOME)) return emptyList()
    val refundEntry = if (refund) this else copy(refund = true)
    val occupied = rows.asSequence().filter { !it.ignored }.mapNotNull { it.linkedId }.toSet()
    if (id in occupied) return emptyList()
    return rows.filter { it.linkedId == null && it.id !in occupied && refundEntry.canLinkTo(it) }
}

private fun LedgerEntry.matchLink(rows: List<LedgerEntry>): LedgerEntry {
    if (legacyExcluded || needsReview || corrected || linkedId != null || amount == null) return this
    if (refund || possibleRefundMatches(rows).isNotEmpty()) return copy(transferCandidates = emptyList())
    val occupied = rows.filter { it.id != id && !it.ignored }.mapNotNull { it.linkedId }.toSet()
    if (id in occupied) return this
    val candidates = rows.filter { other ->
        other.linkedId == null && other.id !in occupied && !other.corrected &&
            kotlin.math.abs(other.at - at) <= LedgerTransferWindowMs && canLinkTo(other) &&
            other.possibleRefundMatches(rows + this).none { it.id == id }
    }
    return copy(
        linkedId = candidates.singleOrNull()?.id,
        transferCandidates = if (candidates.size > 1) candidates.map { it.id } else emptyList()
    )
}

private fun PurposeGateStore.acceptLedgerEvent(context: Context, incoming: LedgerEntry): LedgerEntry? = synchronized(this) {
    val source = incoming.sources.single()
    if (!ledgerEnabled(context) || isLedgerAppExcluded(context, source.app)) return null
    if (incoming.needsReview && ignoreUncertainLedgerEntries(context)) return null
    val rows = ledgerEntries(context)
    if (rows.any { row -> row.sources.any { it.event == source.event } }) return null
    val windowMs = ledgerMergeSeconds(context) * 1000L
    val updated = rows.firstOrNull { row ->
        row.sources.any { it.notificationKey == source.notificationKey &&
            kotlin.math.abs((it.at ?: row.at) - incoming.at) <= windowMs }
    }
    val target = updated ?: rows.filter { !incoming.needsReview && incoming.canMerge(it, windowMs) }
        .minByOrNull { kotlin.math.abs(it.at - incoming.at) }
    val combined = when {
        target == null -> incoming
        updated != null -> {
            val sources = target.sources.map { if (it.notificationKey == source.notificationKey) source else it }
            if (target.corrected || target.linkedId != null || rows.any { it.linkedId == target.id }) {
                target.copy(sources = sources)
            } else if (sources.size == 1) {
                incoming.copy(id = target.id, at = target.at,
                    platform = target.platform.takeIf { target.platformApp != null } ?: incoming.platform,
                    platformApp = target.platformApp,
                    accountApp = target.accountApp, accountOverride = target.accountOverride,
                    expensePurpose = target.expensePurpose.takeIf { incoming.direction == LedgerDirection.EXPENSE },
                    platformCandidates = (target.platformCandidates + incoming.platformCandidates).distinct())
            } else {
                target.copy(sources = sources, amount = sources.mapNotNull { it.amount }.minOrNull() ?: target.amount)
            }
        }
        else -> target.merge(incoming).copy(amount = minOf(target.amount!!, incoming.amount!!))
    }
    val result = combined.matchLink(rows).fillSinglePlatform(context)
    val next = if (target == null) rows + result else rows.map { if (it.id == result.id) result else it }
    if (!writeLedger(context, next)) return null
    result
}

private fun LedgerEntry.fillSinglePlatform(context: Context): LedgerEntry {
    if (!canSetPlatform || platform != null) return this
    val app = recentPlatformCandidates().singleOrNull() ?: return this
    return copy(platform = context.appDisplayName(app), platformApp = app)
}

internal fun PurposeGateStore.addManualLedgerEntry(
    context: Context, amountText: String, direction: LedgerDirection, platformApp: String?, accountApp: String?,
    expensePurpose: LedgerExpensePurpose? = null
): Boolean = synchronized(this) {
    val amount = normalizedAmount(amountText) ?: return false
    val id = UUID.randomUUID().toString()
    val at = System.currentTimeMillis()
    val platformName = platformApp?.let(context::appDisplayName)
    val accountName = accountApp?.let { app ->
        ledgerAccountAppName(context, app) ?: return false
    }
    val entry = LedgerEntry(
        id = id, at = at, amount = amount, currency = LedgerCurrency, direction = direction,
        merchant = null, card = null, corrected = true, platform = platformName, platformApp = platformApp,
        accountApp = accountApp, accountOverride = accountName,
        expensePurpose = expensePurpose.takeIf { direction == LedgerDirection.EXPENSE },
        sources = listOf(LedgerSource(
            app = context.packageName, event = "manual:$id", reference = null, label = "手动记账",
            amount = amount, at = at, platform = platformName
        ))
    )
    writeLedger(context, ledgerEntries(context) + entry)
}

internal fun PurposeGateStore.changeLedgerLink(context: Context, id: String, targetId: String?): Boolean = synchronized(this) {
    val rows = ledgerEntries(context)
    val row = rows.firstOrNull { it.id == id && !it.ignored } ?: return false
    val confirmedRefund = targetId != null && row.possibleRefundMatches(rows).any { it.id == targetId }
    if (targetId != null && !confirmedRefund) {
        val target = rows.firstOrNull { it.id == targetId } ?: return false
        if (row.refund || targetId !in row.transferCandidates || !row.canLinkTo(target) || target.linkedId != null ||
            rows.any { it.id != id && !it.ignored && it.linkedId == targetId }) return false
    }
    writeLedger(context, rows.map {
        if (it.id == id) it.copy(linkedId = targetId, refund = it.refund || confirmedRefund,
            transferCandidates = emptyList(), corrected = true) else it
    })
}

internal fun PurposeGateStore.splitLedger(context: Context, id: String): Boolean = synchronized(this) {
    val rows = ledgerEntries(context)
    val row = rows.firstOrNull { it.id == id && it.sources.size > 1 } ?: return false
    if (row.sources.any { it.amount == null }) return false
    val split = row.sources.mapIndexed { index, source ->
        row.copy(id = if (index == 0) row.id else UUID.randomUUID().toString(),
            amount = source.amount, at = source.at ?: row.at, sources = listOf(source),
            merchant = source.merchant, card = source.card, bank = source.bank,
            platform = source.platform ?: row.platform.takeIf { row.platformApp != null },
            platformApp = row.platformApp.takeIf { source.platform == null },
            platformCandidates = row.platformCandidates.takeIf { source.platform == null }.orEmpty(),
            accountApp = null, accountOverride = null, linkedId = null,
            reviewIds = emptyList(), transferCandidates = emptyList(), corrected = true)
    }
    writeLedger(context, rows.filterNot { it.id == id }.map {
        if (it.linkedId == id) it.copy(linkedId = null, corrected = true) else it
    } + split)
}

internal fun PurposeGateStore.resolveLedger(
    context: Context, entry: LedgerEntry, mergeInto: String? = null
): Boolean = synchronized(this) {
    val rows = ledgerEntries(context)
    val current = rows.firstOrNull { it.id == entry.id && !it.ignored } ?: return false
    if (mergeInto == null) {
        if (!entry.ignored && (entry.amount == null || entry.direction == null)) return false
        val resolved = current.copy(
            amount = entry.amount, direction = entry.direction,
            expensePurpose = current.expensePurpose.takeIf { entry.direction == LedgerDirection.EXPENSE },
            ignored = entry.ignored, uncertain = false, legacyExcluded = false, reviewIds = emptyList(), transferCandidates = emptyList(), corrected = true,
            linkedId = current.linkedId.takeIf { !entry.ignored && current.amount == entry.amount &&
                current.direction == entry.direction }
        ).fillSinglePlatform(context)
        return writeLedger(context, rows.map {
            when {
                it.id == current.id -> resolved
                it.linkedId == current.id && (entry.ignored || current.amount != entry.amount ||
                    current.direction != entry.direction) ->
                    it.copy(linkedId = null, corrected = true)
                else -> it
            }
        })
    }
    val target = rows.firstOrNull { it.id == mergeInto && it.id in current.reviewIds && !it.needsReview && !it.ignored }
        ?: return false
    writeLedger(context, rows.filter { it.id != current.id }.map { row ->
        val next = if (row.id == target.id) target.merge(current).fillSinglePlatform(context) else row
        if (current.id in next.reviewIds) {
            next.copy(reviewIds = (next.reviewIds - current.id + target.id).distinct())
        } else next
    })
}

internal fun PurposeGateStore.setLedgerExpensePurpose(
    context: Context, id: String, purpose: LedgerExpensePurpose?
): Boolean = synchronized(this) {
    val rows = ledgerEntries(context)
    val entry = rows.firstOrNull { it.id == id && !it.ignored && it.direction == LedgerDirection.EXPENSE }
        ?: return false
    if (entry.expensePurpose == purpose) return true
    writeLedger(context, rows.map { if (it.id == id) entry.copy(expensePurpose = purpose) else it })
}

internal fun PurposeGateStore.chooseLedgerPlatform(context: Context, id: String, app: String): Boolean =
    synchronized(this) {
        val rows = ledgerEntries(context)
        val row = rows.firstOrNull { it.id == id && !it.ignored } ?: return@synchronized false
        if (!row.canSetPlatform || app == context.packageName) return@synchronized false
        writeLedger(context, rows.map {
            if (it.id == id) it.copy(platform = context.appDisplayName(app), platformApp = app) else it
        })
    }

private fun ledgerAccountAppName(context: Context, app: String): String? {
    val label = context.appDisplayName(app)
    if (!isLedgerAccountApp(app, label)) return null
    return AccountApps[app] ?: detectedBank(label) ?: label
}

internal fun PurposeGateStore.chooseLedgerAccount(context: Context, id: String, app: String): Boolean =
    synchronized(this) {
        val name = ledgerAccountAppName(context, app) ?: return@synchronized false
        val rows = ledgerEntries(context)
        val entry = rows.firstOrNull { it.id == id && !it.ignored } ?: return@synchronized false
        val previous = entry.refundAccount()
        val sameBank = previous?.name == name.removePrefix("中国") || previous?.name == name
        val updated = entry.copy(
            accountApp = app,
            accountOverride = accountDisplay(name, previous?.tail?.takeIf { sameBank })
        )
        writeLedger(context, rows.map { if (it.id == id) updated else it })
    }

internal fun PurposeGateStore.clearLedgerHistory(context: Context, from: Long, until: Long): Int =
    synchronized(this) {
        val rows = ledgerEntries(context)
        val removed = rows.filter { it.at in from until until }.map { it.id }.toSet()
        if (removed.isEmpty()) return@synchronized 0
        val remaining = rows.filterNot { it.id in removed }.map {
            it.copy(
                linkedId = it.linkedId?.takeUnless(removed::contains),
                reviewIds = it.reviewIds.filterNot(removed::contains),
                transferCandidates = it.transferCandidates.filterNot(removed::contains)
            )
        }
        check(writeLedger(context, remaining)) { "收支记录未能清理" }
        removed.forEach { cancelLedgerReviewNotification(context, it) }
        removed.size
    }

private const val LedgerNotificationPrefix = "ledger:"
private val dismissedLedgerNotifications = LruCache<String, Boolean>(256)

internal fun cancelLedgerReviewNotification(context: Context, id: String) {
    context.getSystemService(NotificationManager::class.java).cancel(LedgerNotificationPrefix + id, 0)
}

internal fun ledgerEnabled(context: Context): Boolean =
    PurposeGateStore.ledgerPrefs(context).getBoolean("enabled", false)

internal const val LedgerIgnoreUncertainKey = "ignore_uncertain_entries"

internal fun ignoreUncertainLedgerEntries(context: Context): Boolean =
    PurposeGateStore.ledgerPrefs(context).getBoolean(LedgerIgnoreUncertainKey, false)

internal fun Context.ledgerListenerEnabled(): Boolean =
    getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(this, LedgerNotificationListener::class.java))

internal fun createLedgerNotificationChannel(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(LedgerChannel, "收支记录", NotificationManager.IMPORTANCE_DEFAULT))
}

internal fun openLedgerNotificationSettings(context: Context) {
    createLedgerNotificationChannel(context)
    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, LedgerChannel))
}

private val LedgerEntry.platformReviewPending: Boolean
    get() = canSetPlatform && platform == null && platformCandidates.size > 1

internal fun LedgerEntry.manualReviewReason(rows: List<LedgerEntry>): String? =
    when {
        ignored -> null
        possibleRefundMatches(rows).isNotEmpty() -> "30 天内有同金额、同账户的支出，请确认原付款"
        needsReview -> reviewReason()
        platformReviewPending -> if (shouldChoosePlatform) "通知未注明交易平台，请从近期应用中选择"
            else "通知未注明交易平台，请从设备应用列表选择"
        else -> null
    }

internal fun notifyLedgerRecorded(context: Context, id: String) = postLedgerNotification(context, id, reviewOnly = false)

internal fun refreshLedgerReviewNotification(context: Context, id: String) =
    postLedgerNotification(context, id, reviewOnly = true)

private fun postLedgerNotification(context: Context, id: String, reviewOnly: Boolean) {
    synchronized(PurposeGateStore) {
        val rows = PurposeGateStore.ledgerEntries(context)
        val updated = rows.firstOrNull { it.id == id && !it.ignored }
        if (updated == null) {
            cancelLedgerReviewNotification(context, id)
            return
        }
        val linked = rows.firstOrNull { !it.ignored && it.linkedId == updated.id }
        val entry = linked ?: updated
        val reviewReason = entry.manualReviewReason(rows)
        if (reviewOnly && reviewReason == null) {
            cancelLedgerReviewNotification(context, entry.id)
            if (entry.id != id) cancelLedgerReviewNotification(context, id)
            return
        }
        publishLedgerNotification(context, rows, entry, reviewReason)
    }
}

private fun publishLedgerNotification(
    context: Context,
    rows: List<LedgerEntry>,
    entry: LedgerEntry,
    reviewReason: String?
) {
    val manager = context.getSystemService(NotificationManager::class.java)
    if (!manager.areNotificationsEnabled() || dismissedLedgerNotifications.get(entry.id) == true) return
    createLedgerNotificationChannel(context)
    val source = entry.sources.first().let { it.label ?: context.appDisplayName(it.app) }
    val possibleDuplicate = entry.reviewIds.isNotEmpty()
    val choosePlatform = entry.platformReviewPending
    val possibleRefund = entry.possibleRefundMatches(rows).isNotEmpty()
    val title = when {
        possibleRefund -> "疑似退款匹配 · ${entry.amountLabel()}"
        choosePlatform -> "请选择交易平台 · ${entry.amountLabel()}"
        entry.refund && entry.linkedId != null -> "退款 ${entry.amountLabel()} 已关联原付款"
        entry.refund -> "退款 ${entry.amountLabel()}，未匹配原付款"
        entry.linkedId != null -> "已识别账户内变动"
        entry.transferCandidates.isNotEmpty() -> "账户内变动待确认"
        possibleDuplicate -> "这是同一笔交易吗？"
        entry.needsReview -> "一笔 ${entry.amountLabel()} 的交易待确认"
        entry.sources.size > 1 -> "已合并 ${entry.sources.size} 条通知，${entry.direction?.label.orEmpty()} ${entry.amountLabel()}"
        else -> "${entry.direction?.label.orEmpty()} ${entry.amountLabel()} 已记账"
    }
    val detail = if (possibleRefund) {
        "30 天内有同金额、同账户的支出，点此确认原付款"
    } else if (choosePlatform) {
        val names = entry.recentPlatformCandidates().take(4).joinToString("、", transform = context::appDisplayName)
        listOfNotNull(names.takeIf { it.isNotBlank() }, reviewReason).joinToString(" · ")
    } else entry.reviewReason() ?: when {
        entry.refund && entry.linkedId == null -> "未匹配原付款，已计入收入"
        entry.refund -> "原付款与退款均不计入统计"
        entry.linkedId != null -> {
            val peer = PurposeGateStore.ledgerEntries(context).firstOrNull { it.id == entry.linkedId }
            listOfNotNull(entry, peer).sortedBy { it.direction == LedgerDirection.INCOME }
                .joinToString(" · ") {
                    (if (it.direction == LedgerDirection.INCOME) "转入 " else "转出 ") + it.amountLabel()
                }
        }
        entry.sources.size > 1 -> entry.sources.joinToString(" · ") {
            (it.label ?: it.app) + (it.amount?.let { value -> " " + value.toPlainString() }.orEmpty())
        }
        else -> listOfNotNull(source, entry.platformLabel(), entry.accountLabel()).distinct().joinToString(" · ")
    }
    val intent = Intent(context, MainActivity::class.java)
        .setAction(LedgerReviewAction)
        .setData(Uri.fromParts("purposegate-ledger", entry.id, null))
        .putExtra(LedgerReviewId, entry.id)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val builder = Notification.Builder(context, LedgerChannel)
        .setSmallIcon(R.drawable.ic_purposegate)
        .setContentTitle(title)
        .setContentText(detail)
        .setStyle(Notification.BigTextStyle().bigText(detail))
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setAutoCancel(reviewReason == null)
        .setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    entry.linkedId?.let { cancelLedgerReviewNotification(context, it) }
    runCatching { manager.notify(LedgerNotificationPrefix + entry.id, 0, builder.build()) }
}

class LedgerNotificationListener : NotificationListenerService() {
    private val worker = Executors.newSingleThreadExecutor()

    override fun onListenerConnected() {
        val context = applicationContext
        worker.execute {
            val manager = context.getSystemService(NotificationManager::class.java)
            // Update existing ledger cards left over from the live notification version.
            manager.activeNotifications.forEach { posted ->
                val tag = posted.tag ?: return@forEach
                if (posted.notification.channelId == LedgerChannel &&
                    posted.notification.flags and Notification.FLAG_ONGOING_EVENT != 0 &&
                    tag.startsWith(LedgerNotificationPrefix)
                ) {
                    notifyLedgerRecorded(context, tag.removePrefix(LedgerNotificationPrefix))
                }
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val receivedAt = System.currentTimeMillis()
        val context = applicationContext
        if (sbn.user != Process.myUserHandle() || sbn.packageName == packageName ||
            !ledgerEnabled(context) || PurposeGateStore.isLedgerAppExcluded(context, sbn.packageName)) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = sbn.notification.extras
        val content = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT)
            .mapNotNull { extras.getCharSequence(it)?.toString() }.distinct().joinToString("\n")
        if (content.isBlank() || worker.isShutdown) return
        worker.execute {
            if (!ledgerEnabled(context) || PurposeGateStore.isLedgerAppExcluded(context, sbn.packageName)) return@execute
            if (PurposeGateStore.excludedLedgerContent(context).any { phrase ->
                    phrase.isNotBlank() && content.contains(phrase, ignoreCase = true)
                }) return@execute
            val record = parseLedgerNotification(
                content, sbn.key, sbn.packageName, sbn.postTime, platformCandidates = { clearlyIdentified ->
                    if (!clearlyIdentified && ignoreUncertainLedgerEntries(context)) return@parseLedgerNotification emptyList()
                    val home = context.packageManager.resolveActivity(
                        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                        android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
                    )?.activityInfo?.packageName
                    foregroundApps(context, receivedAt, since = receivedAt - 30_000L)
                        .filterNot { it == home || it == context.packageName || it == "com.android.systemui" }
                }
            ) { context.appDisplayName(sbn.packageName) } ?: return@execute
            PurposeGateStore.acceptLedgerEvent(context, record)?.let { notifyLedgerRecorded(context, it.id) }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        if (sbn.user != Process.myUserHandle() || sbn.packageName != packageName ||
            (reason != REASON_CANCEL && reason != REASON_CANCEL_ALL)) return
        val tag = sbn.tag ?: return
        if (tag.startsWith(LedgerNotificationPrefix)) {
            dismissedLedgerNotifications.put(tag.removePrefix(LedgerNotificationPrefix), true)
        }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}
