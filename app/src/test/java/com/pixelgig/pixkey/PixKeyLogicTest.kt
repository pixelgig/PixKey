package com.pixelgig.pixkey

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import java.util.Base64

class PixKeyLogicTest {
    private val zone = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 12, 20, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun record(
        id: String,
        provider: String = "OpenRouter",
        label: String = "Key $id",
        details: CredentialDetails = CredentialDetails(),
        key: String = "sk-test-$id-secret",
        expiry: String = "",
        poolId: String = "",
        enabled: Boolean = true,
    ) = CredentialRecord(
        id = id, provider = provider, label = label, apiKey = key,
        details = details.encode(), expiry = expiry, poolId = poolId, enabled = enabled,
    )

    // ------------------------- Budget math -------------------------

    @Test
    fun `daily budget sums only compatible tokens and keeps unknown used unknown`() {
        val a = record("a", details = CredentialDetails(quotas = listOf(QuotaSpec(unit = "tokens", period = "daily", limit = 1000.0, used = 250.0, source = "manual", updatedAt = now))))
        val b = record("b", provider = "Groq", details = CredentialDetails(quotas = listOf(QuotaSpec(unit = "tokens", period = "daily", limit = 2000.0, used = null, source = "manual", updatedAt = now))))
        val c = record("c", provider = "Mistral", details = CredentialDetails(quotas = listOf(QuotaSpec(unit = "requests", period = "daily", limit = 100.0, used = 10.0, source = "manual", updatedAt = now))))
        val summary = computeBudget(BudgetWindow.DAILY, listOf(a, b, c), { parseDetails(it.details) }, emptyList(), now, zone)
        val tokens = summary.units.first { it.unit == "tokens" }
        val requests = summary.units.first { it.unit == "requests" }
        // Tokens never include requests. Used stays unknown because one key is missing "used".
        assertEquals(3000.0, tokens.total!!, 0.001)
        assertNull(tokens.used)
        assertNull(tokens.remaining)
        assertNull(tokens.percentUsed)
        assertEquals(1, tokens.unknownCount)
        assertEquals(100.0, requests.total!!, 0.001)
        assertEquals(10.0, requests.used!!, 0.001)
        assertEquals(90.0, requests.remaining!!, 0.001)
    }

    @Test
    fun `shared pool is counted once across credentials`() {
        val quota = QuotaSpec(unit = "tokens", period = "monthly", limit = 5000.0, used = 1000.0, source = "live", updatedAt = now, poolId = "pool-1")
        val a = record("a", details = CredentialDetails(quotas = listOf(quota)))
        val b = record("b", provider = "Groq", details = CredentialDetails(quotas = listOf(quota.copy(source = "manual"))))
        val summary = computeBudget(BudgetWindow.MONTHLY, listOf(a, b), { parseDetails(it.details) }, emptyList(), now, zone)
        assertEquals(1, summary.poolCount)
        assertEquals(1, summary.lines.size)
        assertEquals(5000.0, summary.units.single().total!!, 0.001)
        assertEquals(4000.0, summary.units.single().remaining!!, 0.001)
        assertTrue(summary.lines.single().shared)
        // Live wins over manual for the same pool.
        assertEquals("live", summary.lines.single().source)
    }

    @Test
    fun `missing data is never turned into zero and currency is listed separately`() {
        val a = record(
            "a",
            details = CredentialDetails(
                quotas = listOf(
                    QuotaSpec(unit = "tokens", period = "daily", limit = null, used = null, source = "unavailable"),
                    QuotaSpec(unit = "currency", period = "balance", currency = "USD", limit = 10.0, used = 2.5, remaining = 7.5, source = "live", updatedAt = now),
                )
            ),
        )
        val summary = computeBudget(BudgetWindow.DAILY, listOf(a), { parseDetails(it.details) }, emptyList(), now, zone)
        val tokens = summary.units.single { it.unit == "tokens" }
        assertNull(tokens.total)
        assertNull(tokens.used)
        assertNull(tokens.remaining)
        assertEquals(1, summary.unknownCount)
        assertEquals(1, summary.currencyBalances.size)
        assertEquals(7.5, summary.currencyBalances.single().amount, 0.001)
        assertEquals("USD", summary.currencyBalances.single().currency)
        // Currency is not part of token totals.
        assertTrue(summary.units.none { it.unit == "currency" })
    }

    @Test
    fun `daily allowance is not extrapolated into a monthly balance`() {
        val a = record("a", details = CredentialDetails(quotas = listOf(QuotaSpec(unit = "tokens", period = "daily", limit = 1000.0, used = 100.0))))
        val daily = computeBudget(BudgetWindow.DAILY, listOf(a), { parseDetails(it.details) }, emptyList(), now, zone)
        val monthly = computeBudget(BudgetWindow.MONTHLY, listOf(a), { parseDetails(it.details) }, emptyList(), now, zone)
        assertEquals(1, daily.lines.size)
        assertEquals(0, monthly.lines.size)
        assertTrue(monthly.units.isEmpty())
    }

    @Test
    fun `measured app usage stays separate and resets countdown is computed`() {
        val a = record("a", details = CredentialDetails())
        val usage = listOf(
            UsageEvent("e1", "a", "OpenRouter", "model-x", now - 1000, 100, 50, source = "measured"),
            UsageEvent("e2", "a", "OpenRouter", "model-x", now - 2 * 86400_000, 999, 999, source = "measured"),
        )
        val summary = computeBudget(BudgetWindow.DAILY, listOf(a), { parseDetails(it.details) }, usage, now, zone)
        assertEquals(150, summary.measuredTokens)
        val line = summary.lines.single()
        assertEquals("measured", line.source)
        assertNull(line.total)
        assertEquals(150, line.measuredTokens)
        // Reset is next midnight UTC after now.
        assertEquals(periodEnd("daily", now, zone), summary.resetsAt)
        assertTrue(summary.resetsAt > now)
        assertFalse(summary.resetsAt - now > 86400_000)
    }

    @Test
    fun `low quota and expiry alerts are raised`() {
        val a = record(
            "a",
            expiry = LocalDate.of(2026, 12, 22).toString(),
            details = CredentialDetails(quotas = listOf(QuotaSpec(unit = "tokens", period = "daily", limit = 100.0, used = 95.0, source = "manual"))),
        )
        val summary = computeBudget(BudgetWindow.DAILY, listOf(a), { parseDetails(it.details) }, emptyList(), now, zone, 85.0)
        assertTrue(summary.alerts.any { it.contains("95%") })
        assertTrue(summary.alerts.any { it.contains("expires in 2d") })
    }

    // ------------------------- Details migration/upgrade -------------------------

    @Test
    fun `legacy 0_3_1 details parse and upgrade reversibly`() {
        val legacyDetails = """{"url":"https://openrouter.ai/api/v1","headers":"X-Test: abc","model":"m1","models":["m1","m2"],"status":"Model list accessible","checked":1700000000000,"live":"Credits remaining: 12.5","quota":"daily tokens 100000, RPM 60","offsets":"30,7,1"}"""
        val old = CredentialRecord(id = "old", provider = "OpenRouter", label = "Legacy", apiKey = "sk-old", details = legacyDetails)
        val upgraded = upgradeRecordV2ToV3(old)
        val parsed = parseDetails(upgraded.details)
        assertEquals("https://openrouter.ai/api/v1", parsed.url)
        assertEquals(listOf("m1", "m2"), parsed.models)
        assertEquals(listOf(30, 7, 1), parsed.reminders)
        assertTrue(parsed.quotas.any { it.period == "daily" && it.limit == 100000.0 && it.unit == "tokens" })
        assertTrue("quotas=${parsed.quotas}", parsed.quotas.any { it.rateWindow == "rpm" && it.limit == 60.0 })
        assertEquals("sk-old", upgraded.apiKey)
        // Idempotent: upgrading again yields the same record.
        assertEquals(upgraded, upgradeRecordV2ToV3(upgraded))
    }

    @Test
    fun `migration verification and rollback recovery`() {
        val source = listOf(record("a"), record("b"))
        val target = source.map { upgradeRecordV2ToV3(it) }
        val okReport = verifyMigration(source, target)
        assertTrue(okReport.ok)
        // Simulated failed migration loses a record and changes a secret; rollback keeps original source.
        val broken = listOf(target.first().copy(apiKey = "sk-changed"))
        val badReport = verifyMigration(source, broken)
        assertFalse(badReport.ok)
        assertTrue(badReport.missingIds.contains("b"))
        assertTrue(badReport.changedSecrets.contains("a"))
        val rolledBack = source
        assertTrue(verifyMigration(source, rolledBack).ok)
    }

    @Test
    fun `duplicate detection finds same provider and key`() {
        val records = listOf(
            record("a", key = "sk-shared-key-1234"),
            record("b", provider = "OpenRouter", key = "sk-shared-key-1234"),
            record("c", key = "sk-unique-key-5678"),
        )
        val groups = duplicateGroups(records)
        assertEquals(1, groups.size)
        assertEquals(setOf("a", "b"), groups.single().map { it.id }.toSet())
    }

    @Test
    fun `merge restore is idempotent and replace uses backup records`() {
        val existing = listOf(record("a", label = "Mine"))
        val incoming = listOf(record("a", label = "Backup"), record("b"))
        val mergedOnce = mergeCredentialRecords(existing, incoming, replace = false)
        val mergedTwice = mergeCredentialRecords(mergedOnce, incoming, replace = false)
        assertEquals(2, mergedOnce.size)
        assertEquals("Mine", mergedOnce.first { it.id == "a" }.label)
        assertEquals(mergedOnce.map { it.id }.toSet(), mergedTwice.map { it.id }.toSet())
        val replaced = mergeCredentialRecords(existing, incoming, replace = true)
        assertEquals("Backup", replaced.first { it.id == "a" }.label)
        assertEquals(2, replaced.size)
    }

    // ------------------------- Backup encryption -------------------------

    private fun samplePayload() = BackupPayload(
        version = 2,
        exportedAt = now,
        credentials = listOf(record("a", expiry = "2027-01-01", details = CredentialDetails(models = listOf("m1"), quotas = listOf(QuotaSpec(limit = 10.0))))),
        settings = mapOf("themeMode" to "dark", "accent" to "mint"),
        favorites = listOf("m1"),
        usage = listOf(UsageEvent("e1", "a", "OpenRouter", "m1", now, 10, 20)),
        nativeArchiveBase64 = "AAEC",
    )

    @Test
    fun `backup round trip with strong KDF`() {
        val payload = samplePayload()
        val sealed = sealBackup(payload, "correct horse battery", iterations = 120_000)
        val opened = openBackup(sealed, "correct horse battery")
        assertEquals(payload, opened)
        val root = PKJson.parseToJsonElement(sealed).jsonObject
        assertEquals("pixkey-backup", root["format"]!!.jsonPrimitive.content)
        assertEquals(2, root["version"]!!.jsonPrimitive.content.toInt())
        assertTrue(root["iterations"]!!.jsonPrimitive.content.toInt() >= 100_000)
    }

    @Test
    fun `backup rejects wrong password and tampered data`() {
        val sealed = sealBackup(samplePayload(), "correct horse battery", iterations = 120_000)
        val wrong = runCatching { openBackup(sealed, "wrong password 123") }.exceptionOrNull()
        assertTrue(wrong is BackupException)
        assertEquals(BackupException.Kind.WRONG_PASSWORD_OR_TAMPER, (wrong as BackupException).kind)
        val root = PKJson.parseToJsonElement(sealed).jsonObject
        val data = root["data"]!!.jsonPrimitive.content
        val tamperedChar = if (data.first() == 'A') 'B' else 'A'
        val tampered = sealed.replace(data, tamperedChar + data.drop(1))
        val bad = runCatching { openBackup(tampered, "correct horse battery") }.exceptionOrNull()
        assertTrue(bad is BackupException)
        assertEquals(BackupException.Kind.WRONG_PASSWORD_OR_TAMPER, (bad as BackupException).kind)
        // Unsupported future version is rejected clearly.
        val future = sealed.replace("\"version\":2", "\"version\":9")
        val futureError = runCatching { openBackup(future, "correct horse battery") }.exceptionOrNull()
        assertEquals(BackupException.Kind.UNSUPPORTED_VERSION, (futureError as BackupException).kind)
        // Short password is rejected on create.
        val short = runCatching { sealBackup(samplePayload(), "short") }.exceptionOrNull()
        assertEquals(BackupException.Kind.EMPTY_PASSWORD, (short as BackupException).kind)
    }

    @Test
    fun `legacy v1 backup imports credentials`() {
        // Build a 0.3.1 envelope exactly like the old Backup.kt did.
        val password = "legacy-password-123"
        val salt = ByteArray(16) { (it + 1).toByte() }
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        val key = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        spec.clearPassword()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val rows = """[["legacy-1","OpenRouter","Old key","sk-old-key","tag","note","agents","2027-02-01","{}"]]"""
        val encrypted = cipher.doFinal(rows.toByteArray(Charsets.UTF_8))
        val b64 = Base64.getEncoder()
        val raw = """{"version":1,"salt":"${b64.encodeToString(salt)}","iv":"${b64.encodeToString(cipher.iv)}","data":"${b64.encodeToString(encrypted)}"}"""
        val payload = openBackup(raw, password)
        assertEquals(1, payload.credentials.size)
        val cred = payload.credentials.single()
        assertEquals("legacy-1", cred.id)
        assertEquals("sk-old-key", cred.apiKey)
        assertEquals("OpenRouter", cred.provider)
        val wrong = runCatching { openBackup(raw, "not-the-password") }.exceptionOrNull()
        assertTrue(wrong is BackupException)
    }

    // ------------------------- Exports -------------------------

    @Test
    fun `exports default to placeholders and escape safely`() {
        val rec = record(
            "a",
            provider = "OpenRouter",
            label = "My 'key'",
            key = "sk-real-secret-value",
            details = CredentialDetails(url = "https://openrouter.ai/api/v1", model = "model-1", headers = "X-Test: va'lue"),
        )
        val details = parseDetails(rec.details)
        val envPlaceholder = buildExport("env", rec, details, "model-1", includeSecret = false)
        assertTrue(envPlaceholder.contains(PLACEHOLDER_KEY))
        assertFalse(envPlaceholder.contains("sk-real-secret-value"))
        val envSecret = buildExport("env", rec, details, "model-1", includeSecret = true)
        assertTrue(envSecret.contains("sk-real-secret-value"))
        // bash escaping of single quotes
        val bash = buildExport("bash", rec, details, "model-1", includeSecret = true)
        assertTrue(bash.contains("'\\''"))
        // PowerShell escaping doubles the single quote inside single quotes.
        val ps = buildExport("powershell", rec, details, "model-1", includeSecret = true)
        assertTrue(ps.contains("My ''key''") || ps.contains("va''lue"))
        // JSON is valid and contains the model and base URL.
        val json = buildExport("json", rec, details, "model-1", includeSecret = false)
        val obj = PKJson.parseToJsonElement(json).jsonObject
        assertEquals("model-1", obj["model"]!!.jsonPrimitive.content)
        assertEquals("https://openrouter.ai/api/v1", obj["baseUrl"]!!.jsonPrimitive.content)
        // Client presets carry expected schema keys.
        val opencode = PKJson.parseToJsonElement(buildExport("opencode", rec, details, "model-1", includeSecret = false)).jsonObject
        assertEquals("@ai-sdk/openai-compatible", opencode["provider"]!!.jsonObject["pixkey"]!!.jsonObject["npm"]!!.jsonPrimitive.content)
        val cline = PKJson.parseToJsonElement(buildExport("cline", rec, details, "model-1", includeSecret = true)).jsonObject
        val clineSettings = cline["providers"]!!.jsonObject["openai-compatible"]!!.jsonObject["settings"]!!.jsonObject
        assertEquals("openai-compatible", clineSettings["client"]!!.jsonPrimitive.content)
        assertEquals("openai-chat", clineSettings["protocol"]!!.jsonPrimitive.content)
        val roo = PKJson.parseToJsonElement(buildExport("roo", rec, details, "model-1", includeSecret = true)).jsonObject
        assertEquals("model-1", roo["openAiModelId"]!!.jsonPrimitive.content)
        val cont = buildExport("continue", rec, details, "model-1", includeSecret = true)
        assertTrue(cont.contains("schema: v1") && cont.contains("roles:"))
        val aider = buildExport("aider", rec, details, "model-1", includeSecret = true)
        assertTrue(aider.contains("openai-api-base:") && aider.contains("openai/model-1"))
        // Secrets are redacted in previews/errors.
        assertFalse(redactSecrets("failed with sk-real-secret-value", listOf("sk-real-secret-value")).contains("sk-real-secret-value"))
        // Every preset records a verification date.
        assertTrue(EXPORT_PRESETS.all { it.verifiedOn == "2026-12-20" && it.source.isNotBlank() && it.schemaNote.isNotBlank() })
    }

    // ------------------------- Models, filters, routing -------------------------

    private fun sampleRows(): List<ModelRow> {
        val meta = ModelMeta(
            id = "fast-cheap", contextLength = 128_000, category = "chat", free = false, vision = true, tools = true,
            reasoning = false, coding = null, inputPricePerM = 0.5, outputPricePerM = 1.5, source = "OpenRouter model listing", publishedAt = now,
        )
        val meta2 = ModelMeta(
            id = "smart-pricey", contextLength = 1_000_000, category = "chat", free = false, vision = false, tools = true,
            reasoning = true, coding = null, inputPricePerM = 10.0, outputPricePerM = 20.0, source = "OpenRouter model listing", publishedAt = now,
        )
        val meta3 = ModelMeta(id = "free-unknown", contextLength = null, category = "chat", free = true, vision = null, tools = null, reasoning = null)
        val offer = listOf(ModelOffer("a", "OpenRouter", "Main", enabled = true, rateLimits = emptyList(), quotaKnown = true))
        return listOf(
            ModelRow(meta, offer, enabled = true, favorite = true, pinned = false, lastUsedAt = now, measuredTokens = 100),
            ModelRow(meta2, offer, enabled = false, favorite = false, pinned = true, lastUsedAt = 0, measuredTokens = 0),
            ModelRow(meta3, offer, enabled = true, favorite = false, pinned = false, lastUsedAt = now - 1000, measuredTokens = 50),
        )
    }

    @Test
    fun `model filters cover capabilities, price, context and favorites`() {
        val rows = sampleRows()
        assertEquals(listOf("fast-cheap"), filterModels(rows, ModelFilter(vision = true, tools = true)).map { it.meta.id })
        assertEquals(listOf("smart-pricey"), filterModels(rows, ModelFilter(reasoning = true)).map { it.meta.id })
        assertEquals(listOf("free-unknown"), filterModels(rows, ModelFilter(freeOnly = true)).map { it.meta.id })
        assertEquals(listOf("fast-cheap", "smart-pricey"), filterModels(rows, ModelFilter(paidOnly = true)).map { it.meta.id })
        assertEquals(listOf("smart-pricey"), filterModels(rows, ModelFilter(minContext = 1_000_000)).map { it.meta.id })
        assertEquals(listOf("fast-cheap"), filterModels(rows, ModelFilter(favoritesOnly = true)).map { it.meta.id })
        assertEquals(listOf("fast-cheap", "smart-pricey"), filterModels(rows, ModelFilter(category = "chat", tools = true, provider = "OpenRouter")).map { it.meta.id })
        // Unknown capability is not shown as true, so a vision filter excludes it.
        assertTrue(filterModels(rows, ModelFilter(vision = true)).none { it.meta.id == "free-unknown" })
    }

    @Test
    fun `routing honors disabled entries, cost limits and missing metrics`() {
        val rows = sampleRows()
        val metrics = mapOf(
            "fast-cheap" to LocalMetricAgg("fast-cheap", samples = 10, ok = 10, ttftMsSum = 2000.0, totalMsSum = 10_000.0, completionTokens = 500, lastUsedAt = now),
            "free-unknown" to LocalMetricAgg("free-unknown", samples = 10, ok = 5, ttftMsSum = 1000.0, totalMsSum = 5000.0, completionTokens = 200, lastUsedAt = now),
        )
        // Fastest picks fast-cheap (50 tok/s vs 40), disabled smart-pricey is excluded.
        val fastest = chooseRoute(rows, metrics, RoutingConfig(mode = "fastest"))
        assertEquals("fast-cheap", fastest.modelId)
        // Cost limit excludes unknown price and over-limit price: only fast-cheap fits.
        val limited = chooseRoute(rows, metrics, RoutingConfig(mode = "fastest", costLimitPerMillion = 5.0))
        assertEquals("fast-cheap", limited.modelId)
        // Very low cost limit excludes everything (unknown prices are not assumed cheap).
        val none = chooseRoute(rows, metrics, RoutingConfig(mode = "fastest", costLimitPerMillion = 0.1))
        assertNull(none.modelId)
        assertTrue(none.reason.contains("cost limit"))
        // Reliable uses reliability; tie or missing data does not invent scores.
        val reliable = chooseRoute(rows, metrics, RoutingConfig(mode = "reliable"))
        assertEquals("fast-cheap", reliable.modelId)
        // Smartest has no intelligence metric: falls back to manual order with note.
        val smartest = chooseRoute(rows, metrics, RoutingConfig(mode = "smartest"))
        assertNotNull(smartest.modelId)
        assertTrue(smartest.reason.contains("No measured scores") || smartest.reason.contains("manual"))
        // Manual with preferred model picks it.
        val manual = chooseRoute(rows, metrics, RoutingConfig(mode = "manual"), preferredModel = "free-unknown")
        assertEquals("free-unknown", manual.modelId)
        // Disabled rows are never chosen even as the only scored model.
        val onlyDisabled = rows.map { if (it.meta.id == "fast-cheap") it.copy(enabled = false) else it }
        assertFalse(chooseRoute(onlyDisabled, metrics, RoutingConfig(mode = "fastest")).modelId == "fast-cheap")
    }

    @Test
    fun `scores stay unknown without local samples`() {
        val scores = scoresFor(null)
        assertNull(scores.reliability)
        assertNull(scores.speed)
        assertNull(scores.intelligence)
        assertNull(scores.guardrails)
        val agg = LocalMetricAgg("m", samples = 4, ok = 3, ttftMsSum = 800.0, totalMsSum = 4000.0, completionTokens = 400, lastUsedAt = now)
        val s = scoresFor(agg)
        assertEquals(75.0, s.reliability!!, 0.001)
        assertEquals(100.0, s.speed!!, 0.001)
        assertNull(s.intelligence)
        assertNotNull(s.source)
        assertTrue(s.source!!.contains("4 samples"))
    }

    @Test
    fun `model rows merge providers and honor disabled models`() {
        val d1 = CredentialDetails(models = listOf("m1"), modelMeta = mapOf("m1" to ModelMeta(id = "m1", contextLength = 128_000, tools = true, source = "listing")), disabledModels = listOf("m1"))
        val d2 = CredentialDetails(models = listOf("m1"), modelMeta = mapOf("m1" to ModelMeta(id = "m1", contextLength = 1_000_000, vision = true, source = "listing")))
        val rows = buildModelRows(
            listOf(record("a", provider = "OpenRouter", details = d1), record("b", provider = "Groq", details = d2)),
            { parseDetails(it.details) }, emptySet(), emptySet(), emptyList(),
        )
        val row = rows.single()
        assertEquals("m1", row.meta.id)
        assertEquals(setOf("OpenRouter", "Groq"), row.offers.map { it.provider }.toSet())
        assertEquals(128_000, row.meta.contextLength)
        assertTrue(row.meta.vision == true)
        assertTrue(row.meta.tools == true)
        // Only the first credential disabled it; the second still offers it enabled.
        assertTrue(row.enabled)
        assertEquals(1, row.offers.count { it.enabled })
    }

    // ------------------------- Validation helpers -------------------------

    @Test
    fun `url headers and secret masking validate safely`() {
        assertTrue(isValidHttpsUrl("https://api.example.com/v1"))
        assertFalse(isValidHttpsUrl("http://api.example.com/v1"))
        assertFalse(isValidHttpsUrl("https://user:pass@api.example.com/v1"))
        assertFalse(isValidHttpsUrl("https://api.example.com/v1?x=1"))
        val headers = parseCustomHeaders("X-Test: ok\nAuthorization: Bearer nope\nhost: evil\nBad Line")
        assertEquals(listOf("X-Test" to "ok"), headers)
        assertEquals("X-Test: secr…alue", maskHeaders("X-Test: secretvalue"))
        assertTrue(maskHeaders("X-Test: secretvalue").let { it != "X-Test: secretvalue" && !it.contains("secretvalue") })
        assertEquals("sk-t…2345", maskSecret("sk-test-12345"))
        assertFalse(maskSecret("sk-test-12345").contains("test-1"))
        assertTrue(isValidHttpsUrl("https://openrouter.ai/api/v1"))
    }

    @Test
    fun `reset boundaries use local calendar periods`() {
        val dailyEnd = periodEnd("daily", now, zone)
        assertEquals(ZonedDateTime.of(2026, 12, 21, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), dailyEnd)
        val weeklyEnd = periodEnd("weekly", now, zone)
        assertEquals(java.time.DayOfWeek.MONDAY, java.time.Instant.ofEpochMilli(weeklyEnd).atZone(zone).dayOfWeek)
        val monthlyEnd = periodEnd("monthly", now, zone)
        assertEquals(2027, java.time.Instant.ofEpochMilli(monthlyEnd).atZone(zone).year)
        assertEquals(1, java.time.Instant.ofEpochMilli(monthlyEnd).atZone(zone).dayOfMonth)
    }
}
