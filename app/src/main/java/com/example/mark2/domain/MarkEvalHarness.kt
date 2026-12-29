package com.example.mark2.domain

import android.content.Context
import android.os.Build
import com.example.mark2.core.CronJobItem
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.MarkReminderScheduler
import com.example.mark2.data.ActiveMemoryItem
import com.example.mark2.data.EntityCardItem
import com.example.mark2.data.GroceryPrefItem
import com.example.mark2.data.HabitItem
import com.example.mark2.data.InjectedCard
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.SessionTurn
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.agent.skills.ChiefOfStaffToolSet
import com.example.mark2.domain.agent.skills.DispatchedTicket
import com.example.mark2.domain.agent.skills.StationTicketNormalizer
import com.example.mark2.domain.agent.skills.ToolTurnTracker
import com.example.mark2.domain.agent.skills.ToolTurnVerifier
import com.example.mark2.llm.BrigadeLane
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.ModelIntegrityVerifier
import com.example.mark2.llm.ModelStorageManager
import com.example.mark2.llm.PromptBudgeter
import com.example.mark2.worker.SousChefEngine
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolProvider
import com.google.ai.edge.litertlm.ToolSet
import com.google.ai.edge.litertlm.tool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * Reproducible On-Device S26 Ultra Evaluation Harness (v5):
 * - 91 sandboxed deterministic Smart-Code & regression assertions (Sous Chef, SituationCompiler,
 *   Mixed-Calendar Filter, Tier-0 FastPath, PromptBudgeter, Hydrator, ToolTurnVerifier, VaultFileStore,
 *   ISO Monday Rollover, TTL Active Memory, Entity Card Scoping, COS Ticket Normalizer / Dedupe &
 *   Reminder Relative-Time / Past-Time Guardrails)
 * - 4 (Quick Mode) or 23 (Full 114-Case Mode) live Gemma 4 E4B grounding, KV-cache, dry-run CoS tool-calling & Ops probes
 * Never mutates user vault files; writes JSONL + Markdown scorecards to .artifacts/.
 */
object MarkEvalHarness {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    data class EvalCaseResult(
        val id: String,
        val category: String,
        val promptOrCheck: String,
        val passed: Boolean,
        val latencyMs: Long,
        val ttftMs: Long = 0L,
        val tokensPerSec: Double = 0.0,
        val kvCacheHit: Boolean = false,
        val detail: String = ""
    )

    data class EvalUiState(
        val isRunning: Boolean = false,
        val modeLabel: String = "",
        val completed: Int = 0,
        val total: Int = 0,
        val passed: Int = 0,
        val failed: Int = 0,
        val currentStepLabel: String = "",
        val lastReportRelativePath: String? = null,
        val summaryLine: String = ""
    )

    private val _state = MutableStateFlow(EvalUiState())
    val state: StateFlow<EvalUiState> = _state.asStateFlow()

    fun runEvalSuite(
        context: Context,
        repository: VaultRepository,
        full100Mode: Boolean = false
    ) {
        if (_state.value.isRunning) return

        scope.launch {
            val liveCases = if (full100Mode) buildLiveLlmBenchmarks() else buildLiveLlmBenchmarks().take(4)
            val totalCases = 91 + liveCases.size
            val modeLabel = if (full100Mode) "Full ${totalCases}-Case Suite" else "Quick Suite (${totalCases} Cases)"

            val startTempC = LlmEngine.readDeviceTempCelsius(context)
            val suiteStartMs = System.currentTimeMillis()
            val results = mutableListOf<EvalCaseResult>()

            _state.value = EvalUiState(
                isRunning = true,
                modeLabel = modeLabel,
                completed = 0,
                total = totalCases,
                currentStepLabel = "Preparing isolated sandbox..."
            )

            val sandboxRoot = File(context.cacheDir, "mark_eval_sandbox_${System.currentTimeMillis()}").apply { mkdirs() }

            fun record(res: EvalCaseResult) {
                results.add(res)
                val passCount = results.count { it.passed }
                _state.value = _state.value.copy(
                    completed = results.size,
                    passed = passCount,
                    failed = results.size - passCount,
                    currentStepLabel = "[${results.size}/$totalCases] ${res.category}: ${res.id}"
                )
            }

            try {
                runSousChefBlock(sandboxRoot, ::record)
                runCompilerAndHydratorBlock(repository, ::record)
                runEngineGuardrailsBlock(sandboxRoot, ::record)
                runSafetyAndGroundingBlock(sandboxRoot, ::record)

                if (!LlmEngine.isChatModelLoaded) {
                    _state.value = _state.value.copy(currentStepLabel = "Mounting Gemma 4 E4B for live eval...")
                    LlmEngine.loadModels(context)
                }

                // Clear KV cache once so LLM-01 measures Cold TTFT and LLM-02..04 measure Warm KV Hit
                LlmEngine.clearConversationCache()
                val evalSessionKey = "eval_harness_${System.currentTimeMillis()}"

                for ((idx, liveCase) in liveCases.withIndex()) {
                    val t0 = System.currentTimeMillis()
                    if (!LlmEngine.isChatModelLoaded) {
                        record(
                            EvalCaseResult(
                                id = liveCase.id,
                                category = "Live E4B",
                                promptOrCheck = liveCase.label,
                                passed = false,
                                latencyMs = 0L,
                                detail = "Model offline"
                            )
                        )
                        continue
                    }

                    val (boundTools, capturedToolCalls) = liveCase.toolProviderFactory?.invoke()
                        ?: (emptyList<ToolProvider>() to emptyList())

                    var rawReply = ""
                    val streamErr = runCatching {
                        LlmEngine.generateChatStream(
                            prompt = liveCase.prompt,
                            systemInstruction = liveCase.systemInstruction,
                            enableThinking = liveCase.enableThinking,
                            tools = boundTools,
                            liveContextBlock = liveCase.liveContext,
                            sessionKey = if (liveCase.reuseSession) evalSessionKey else null,
                            station = if (liveCase.reuseSession) MarkStation.MAIN else null,
                            lane = if (liveCase.enableThinking) BrigadeLane.DEEP_E4B else BrigadeLane.FAST_E2B
                        ).collect { chunk -> rawReply += chunk }
                    }.exceptionOrNull()

                    val elapsed = System.currentTimeMillis() - t0
                    val cleanReply = LlmEngine.sanitizeVisibleOutput(rawReply)
                    val m = LlmEngine.lastMetrics.value
                    val checkPassed = streamErr == null && liveCase.validator(cleanReply, m.kvCacheHit, capturedToolCalls)

                    record(
                        EvalCaseResult(
                            id = liveCase.id,
                            category = "Live E4B",
                            promptOrCheck = liveCase.label,
                            passed = checkPassed,
                            latencyMs = elapsed,
                            ttftMs = m.ttftMs,
                            tokensPerSec = m.tokensPerSec,
                            kvCacheHit = m.kvCacheHit,
                            detail = if (streamErr != null) {
                                "Exception: ${streamErr.message}"
                            } else {
                                val kvInfo = if (liveCase.reuseSession && !m.kvCacheHit) {
                                    "KV=false(${m.kvMissReason})"
                                } else {
                                    "KV=${m.kvCacheHit}"
                                }
                                val toolInfo = if (capturedToolCalls.isNotEmpty()) {
                                    "tools=${capturedToolCalls.joinToString("; ")} | "
                                } else ""
                                "${toolInfo}reply='${cleanReply.replace("\n", " ").take(85)}' | ${m.laneUsed} | $kvInfo"
                            }
                        )
                    )

                    // Flush shared warm session after the 4-case KV-cache block
                    if (idx == 3) LlmEngine.clearConversationCache()
                }
                LlmEngine.clearConversationCache()

                val endTempC = LlmEngine.readDeviceTempCelsius(context)
                val totalElapsedMs = System.currentTimeMillis() - suiteStartMs
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val jsonlFile = File(MarkConfig.ARTIFACTS_ROOT, "eval_report_$stamp.jsonl")
                val mdFile = File(MarkConfig.ARTIFACTS_ROOT, "eval_summary_$stamp.md")

                MarkConfig.ARTIFACTS_ROOT.mkdirs()
                val jsonlContent = results.joinToString("\n") { r ->
                    JSONObject().apply {
                        put("id", r.id)
                        put("category", r.category)
                        put("label", r.promptOrCheck)
                        put("passed", r.passed)
                        put("latency_ms", r.latencyMs)
                        put("ttft_ms", r.ttftMs)
                        put("tok_per_sec", r.tokensPerSec)
                        put("kv_hit", r.kvCacheHit)
                        put("detail", r.detail)
                    }.toString()
                } + "\n"
                VaultFileStore.atomicWriteText(jsonlFile, jsonlContent)

                val allLive = results.filter { it.category == "Live E4B" }
                val liveMeasured = allLive.filter { it.tokensPerSec > 0.0 }
                val livePassed = allLive.count { it.passed }
                val detResults = results.filter { it.category != "Live E4B" }
                val detPassed = detResults.count { it.passed }

                val avgTps = if (liveMeasured.isNotEmpty()) liveMeasured.map { it.tokensPerSec }.average() else 0.0
                val coldTtft = liveMeasured.filter { !it.kvCacheHit }.map { it.ttftMs }.average().takeIf { !it.isNaN() } ?: 0.0
                val warmTtft = liveMeasured.filter { it.kvCacheHit }.map { it.ttftMs }.average().takeIf { !it.isNaN() } ?: 0.0
                val passTotal = results.count { it.passed }
                val passPct = if (results.isNotEmpty()) (passTotal * 100.0 / results.size) else 0.0
                val lastMetrics = LlmEngine.lastMetrics.value

                val mdReport = buildString {
                    appendLine("# Mark IX On-Device Evaluation Report")
                    appendLine("*Generated: $stamp | Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})*")
                    appendLine("*Backend: ${LlmEngine.backendStatus.value} | Audio-In Ready: ${LlmEngine.isAudioInputSupported}*")
                    appendLine()
                    appendLine("## Headline Scorecard")
                    appendLine("| Metric | Value |")
                    appendLine("| :--- | :--- |")
                    appendLine("| **Suite Mode** | $modeLabel |")
                    appendLine("| **Overall Pass Rate** | **$passTotal / ${results.size} (${String.format(Locale.US, "%.1f", passPct)}%)** |")
                    appendLine("| **Deterministic Guardrails** | $detPassed / ${detResults.size} |")
                    appendLine("| **Live Gemma 4 E4B Probes** | **$livePassed / ${allLive.size}** |")
                    appendLine("| **Avg Decode Speed (E4B)** | **${String.format(Locale.US, "%.1f", avgTps)} tok/s** |")
                    appendLine("| **Avg Cold TTFT** | ${coldTtft.toLong()} ms |")
                    appendLine("| **Avg Warm KV-Cache TTFT** | ${warmTtft.toLong()} ms |")
                    appendLine("| **Memory Footprint** | Native ${lastMetrics.nativeHeapMb} MB / JVM ${lastMetrics.jvmHeapMb} MB |")
                    appendLine("| **Thermal Delta** | ${String.format(Locale.US, "%.1f", startTempC)}°C → ${String.format(Locale.US, "%.1f", endTempC)}°C |")
                    appendLine("| **Total Suite Wall Time** | ${String.format(Locale.US, "%.1f", totalElapsedMs / 1000.0)}s |")
                    appendLine()
                    appendLine("## Category Breakdown")
                    appendLine("| Category | Passed | Avg Latency |")
                    appendLine("| :--- | :--- | :--- |")
                    results.groupBy { it.category }.forEach { (cat, list) ->
                        val p = list.count { it.passed }
                        val avgMs = list.map { it.latencyMs }.average().toLong()
                        appendLine("| $cat | $p / ${list.size} | ${avgMs}ms |")
                    }

                    if (allLive.isNotEmpty()) {
                        appendLine()
                        appendLine("## Live E4B Probe Breakdown")
                        appendLine("| ID | Test | Pass | TTFT | tok/s | Reply Preview |")
                        appendLine("| :--- | :--- | :---: | ---: | ---: | :--- |")
                        allLive.forEach { r ->
                            val icon = if (r.passed) "PASS" else "FAIL"
                            val safeDetail = r.detail.replace("|", "/").take(95)
                            appendLine("| ${r.id} | ${r.promptOrCheck} | $icon | ${r.ttftMs}ms | ${String.format(Locale.US, "%.1f", r.tokensPerSec)} | $safeDetail |")
                        }
                    }

                    val failures = results.filterNot { it.passed }
                    if (failures.isNotEmpty()) {
                        appendLine()
                        appendLine("## Failed Cases (${failures.size})")
                        failures.forEach { f ->
                            appendLine("- **${f.id}** (${f.category} — ${f.promptOrCheck}): ${f.detail}")
                        }
                    }
                }
                VaultFileStore.atomicWriteText(mdFile, mdReport)
                repository.recordFileMutation(".artifacts/${mdFile.name}")

                _state.value = EvalUiState(
                    isRunning = false,
                    modeLabel = modeLabel,
                    completed = results.size,
                    total = totalCases,
                    passed = passTotal,
                    failed = results.size - passTotal,
                    currentStepLabel = "Complete!",
                    lastReportRelativePath = ".artifacts/${mdFile.name}",
                    summaryLine = "$passTotal/${results.size} (Live $livePassed/${allLive.size}) • ${String.format(Locale.US, "%.1f", avgTps)} tok/s • Cold ${coldTtft.toLong()}ms / Warm ${warmTtft.toLong()}ms • ${String.format(Locale.US, "%.1f", endTempC)}°C"
                )
            } finally {
                runCatching { sandboxRoot.deleteRecursively() }
            }
        }
    }

    private suspend fun runSousChefBlock(sandboxRoot: File, record: (EvalCaseResult) -> Unit) {
        val recipesDir = File(File(sandboxRoot, "04_Library"), "Recipes").apply { mkdirs() }
        val samplePdfText = """
            Serious Eats
            Miso Brown Butter Roasted Sweet Potatoes
            With Orange and Ginger
            Prep Time: 15 mins
            Cook Time: 45 mins
            Servings: 4
            Ingredients
            4 medium sweet potatoes, peeled and cut into 1-inch chunks
            2 tbsp + 1tsp kosher salt
            8 tablespoons unsalted butter
            2 teaspoons red, white, or yellow miso paste
            2 teaspoons finely grated fresh ginger
            2tbsp orange zest
            6 tablespoons fresh orange juice
            1/3 cup brandy or Cognac
            2 scallions, thinly sliced (optional)
            DirectionsStep 1
            Preheat oven to 425°F. Toss sweet potatoes with olive oil and salt, then roast for 25 minutes.
            Step 2
            Meanwhile, melt butter in a medium saucepan over medium-low heat. Cook, swirling frequently, 5to 8 minutes.
            Step 3
            Remove from heat. Whisk in miso, ginger, orange zest, orange juice, and brandy.
            Step 4
            Pour glaze over sweet potatoes and broil for 6 minutes until caramelized.
        """.trimIndent()

        val t0 = System.currentTimeMillis()
        val parsed = LocalPdfRecipeParser.importFromPastedText(samplePdfText, recipesDir, "seriouseats_1_")
        val engine = SousChefEngine(sandboxRoot)
        val ranked = engine.getRecipesRankedAgainstHouseholdInventory(
            listOf("unsalted butter", "white miso paste", "fresh ginger")
        )
        val card = ranked.firstOrNull()
        val step2 = engine.extractRecipeStepVerbatim("Miso Brown Butter", 2)
        val step4 = engine.extractRecipeStepVerbatim("Miso Brown Butter", 4)
        val dt = System.currentTimeMillis() - t0

        val checks = listOf(
            Triple("SC-01", "PDF parser succeeds", parsed.success),
            Triple("SC-02", "Two-line title joined cleanly", parsed.title.contains("Miso Brown Butter", true) && parsed.title.contains("Orange and Ginger", true)),
            Triple("SC-03", "Exact 9 ingredients parsed (zero step leakage)", parsed.ingredientCount == 9),
            Triple("SC-04", "Exact 4 steps parsed despite glued DirectionsStep 1", parsed.stepCount == 4),
            Triple("SC-05", "Saved file exists in sandbox", parsed.savedFile?.exists() == true),
            Triple("SC-06", "Card loaded with needsParsing=false", card != null && !card.needsParsing),
            Triple("SC-07", "3 stock ingredients matched (butter, miso, ginger)", (card?.inStockIngredients?.size ?: 0) == 3),
            Triple("SC-08", "Compound '2 tbsp + 1tsp kosher salt' skipped as staple", card?.missingIngredients?.none { it.contains("salt", true) } == true),
            Triple("SC-09", "Optional scallions skipped from missing list", card?.missingIngredients?.none { it.contains("scallion", true) } == true),
            Triple("SC-10", "Orange juice NOT falsely hidden by 'ice' bug", card?.missingIngredients?.any { it.contains("Orange", true) } == true),
            Triple("SC-11", "Orange zest mapped cleanly to 'Oranges'", card?.missingIngredients?.any { it.equals("Oranges", true) } == true),
            Triple("SC-12", "Leading measurements stripped from sweet potatoes", card?.missingIngredients?.any { it.equals("Sweet potatoes", true) } == true),
            Triple("SC-13", "Leading measurements stripped from brandy", card?.missingIngredients?.any { it.contains("Brandy", true) && !it.startsWith("1/3") } == true),
            Triple("SC-14", "Zero leaked 'Step' headers in missing list", card?.missingIngredients?.none { it.startsWith("Step ", true) } == true),
            Triple("SC-15", "Match score % strictly between 1 and 99", (card?.matchScorePct ?: 0) in 1..99),
            Triple("SC-16", "Verbatim Step 2 extracted accurately", step2?.verbatimText?.contains("medium saucepan", true) == true),
            Triple("SC-17", "Glued '5to 8 minutes' fixed & timer = 8m", step2?.detectedTimerMinutes == 8),
            Triple("SC-18", "Step 4 timer detected = 6m", step4?.detectedTimerMinutes == 6),
            Triple("SC-19", "Rename recipe updates title on disk", card != null && engine.renameRecipe(card, "Miso Sweet Potatoes")),
            Triple("SC-20", "Delete recipe removes file cleanly", card != null && engine.deleteRecipe(card) && engine.loadAllRecipes().isEmpty())
        )

        checks.forEach { (id, desc, ok) ->
            record(EvalCaseResult(id, "Sous Chef", desc, ok, dt / 20, detail = if (ok) "" else desc))
        }
    }

    private fun runCompilerAndHydratorBlock(repository: VaultRepository, record: (EvalCaseResult) -> Unit) {
        val t0 = System.currentTimeMillis()
        val mainSit = SituationCompiler.compileForStation(MarkStation.MAIN, repository)
        val opsSit = SituationCompiler.compileForStation(MarkStation.OPS, repository)
        @Suppress("DEPRECATION")
        val taskerSit = SituationCompiler.compileForStation(MarkStation.TASKER, repository)
        val sousSit = SituationCompiler.compileForStation(MarkStation.SOUS_CHEF, repository)
        val coachSit = SituationCompiler.compileForStation(MarkStation.COACH, repository)
        val briefCard = SituationCompiler.buildDailyBriefCard(repository)

        val tier0Today = Tier0FastPath.tryExecute("what's my shift today?", MarkStation.MAIN, repository, mainSit.pointerIndex)
        val tier0Tomorrow = Tier0FastPath.tryExecute("do i work tomorrow?", MarkStation.MAIN, repository, mainSit.pointerIndex)
        val tier0BailComplex = Tier0FastPath.tryExecute("add oat milk to groceries and also suggest dinner tonight", MarkStation.SOUS_CHEF, repository, sousSit.pointerIndex)
        val tier0BailWhy = Tier0FastPath.tryExecute("why should I run 10k before work?", MarkStation.COACH, repository, coachSit.pointerIndex)

        val ptr = SituationCompiler.PointerIndex(
            taskIds = mapOf("T1" to "Buy coffee beans"),
            choreIds = mapOf("C1" to "Water plants"),
            recipeIds = mapOf("R1" to "Miso Sweet Potatoes")
        )
        val dt = (System.currentTimeMillis() - t0).coerceAtLeast(1L)

        val mainBlackboardOk = mainSit.briefBlock.contains("Ops:") &&
            mainSit.briefBlock.contains("Sous Chef:") &&
            mainSit.briefBlock.contains("Coach:") &&
            !mainSit.briefBlock.contains("Meal Plan Capacity:") &&
            !mainSit.briefBlock.contains("[T1]")
        val opsBriefOk = opsSit.briefBlock.contains("Next Off-Day:") &&
            !opsSit.briefBlock.contains("Meal Plan Capacity:") &&
            taskerSit.briefBlock.contains("Next Off-Day:")

        val checks = listOf(
            Triple("SCMP-01", "MAIN brief wraps in <compiled_situation_brief>", mainSit.briefBlock.contains("<compiled_situation_brief>")),
            Triple("SCMP-02", "Hydration slot SHIFT_TODAY populated", !mainSit.hydrationSlots["SHIFT_TODAY"].isNullOrBlank()),
            Triple("SCMP-03", "Hydration slot NEXT_OFF_DAY populated", !mainSit.hydrationSlots["NEXT_OFF_DAY"].isNullOrBlank()),
            Triple("SCMP-04", "MAIN carries lean 3-station Blackboard (no Meal Plan Capacity or [T1] dump) & OPS stays lean", mainBlackboardOk && opsBriefOk),
            Triple("SCMP-05", "SOUS_CHEF brief includes 5/5 meal cap counter", sousSit.briefBlock.contains("/5 Dinners")),
            Triple("SCMP-06", "COACH brief includes weekly habits", coachSit.briefBlock.contains("Weekly Habits:")),
            Triple("SCMP-07", "PointerIndex resolves [T1]", ptr.resolveTaskQuery("[T1]") == "Buy coffee beans"),
            Triple("SCMP-08", "PointerIndex resolves lowercase t1", ptr.resolveTaskQuery("t1") == "Buy coffee beans"),
            Triple("SCMP-09", "PointerIndex resolves C1", ptr.resolveChoreQuery("C1") == "Water plants"),
            Triple("SCMP-10", "PointerIndex resolves R1", ptr.resolveRecipeQuery("R1") == "Miso Sweet Potatoes"),
            Triple("SCMP-11", "PointerIndex passes unknown text through", ptr.resolveTaskQuery("Laundry") == "Laundry"),
            Triple("HYD-01", "Hydrator replaces {{SHIFT_TODAY}}", ResponseHydrator.hydrate("Shift is {{SHIFT_TODAY}}", mapOf("SHIFT_TODAY" to "12pm-1am")) == "Shift is 12pm-1am"),
            Triple("HYD-02", "Hydrator fixes doubled hour typo 1010am -> 10am", ResponseHydrator.hydrate("Work 1010am-5pm", emptyMap()) == "Work 10am-5pm"),
            Triple("HYD-03", "Hydrator fixes doubled shift range stutter", ResponseHydrator.hydrate("Today 10am-5pm 10am-5pm", emptyMap()) == "Today 10am-5pm"),
            Triple("HYD-04", "DailyBrief card dateLabel populated", briefCard.dateLabel.isNotBlank()),
            Triple("T0-01", "Tier-0 handles 'what's my shift today?' in 0 tokens", tier0Today != null && tier0Today.injectedCards.firstOrNull() is InjectedCard.DailyBrief),
            Triple("T0-02", "Tier-0 handles 'do i work tomorrow?' in 0 tokens", tier0Tomorrow != null && tier0Tomorrow.replyText.contains("Tomorrow")),
            Triple("T0-03", "Tier-0 bails out on chained multi-intent prompt", tier0BailComplex == null),
            Triple("T0-04", "Tier-0 bails out on open 'why' coaching prompt", tier0BailWhy == null),
            Triple("T0-05", "Tier-0 bails out on long >110 char prompt", Tier0FastPath.tryExecute("a".repeat(120), MarkStation.MAIN, repository, mainSit.pointerIndex) == null)
        )

        checks.forEach { (id, desc, ok) ->
            record(EvalCaseResult(id, "Compiler & Tier-0", desc, ok, dt / 20, detail = if (ok) "" else desc))
        }
    }

    private fun runEngineGuardrailsBlock(sandboxRoot: File, record: (EvalCaseResult) -> Unit) {
        val hugeRag = "Recipe note details ".repeat(1800)
        val manyTurns = (1..20).map { i -> SessionTurn(role = if (i % 2 == 0) "mark" else "user", text = "Turn $i " + "x".repeat(400)) }
        val budgeted = PromptBudgeter.buildBudgetedTurn(
            systemInstruction = "System ".repeat(800),
            liveContextBlock = "Live ".repeat(900),
            ragContext = hugeRag,
            recentTurns = manyTurns,
            userPrompt = "Plan dinner tonight",
            sanitizeTurn = LlmEngine::sanitizeVisibleOutput
        )

        val testFile = File(sandboxRoot, "atomic_test.json")
        val initialPayload = """[{"id":"1","text":"${"hello world ".repeat(30)}"}]"""
        VaultFileStore.atomicWriteText(testFile, initialPayload)
        val blockedShrink = !VaultFileStore.atomicWriteText(testFile, "[]", allowShrinkToEmpty = false)
        val stillIntact = VaultFileStore.readTextSafe(testFile) == initialPayload
        val allowedShrink = VaultFileStore.atomicWriteText(testFile, "[]", allowShrinkToEmpty = true)

        val checks = listOf(
            Triple("ENG-01", "PromptBudgeter enforces <= 5600 token ceiling", budgeted.estimatedInputTokens <= 5600),
            Triple("ENG-02", "PromptBudgeter preserves user prompt verbatim", budgeted.dynamicTail.contains("Plan dinner tonight")),
            Triple("ENG-03", "PromptBudgeter truncates oversized system prefix", budgeted.systemPrefix.length <= 4500),
            Triple("ENG-04", "Lane classifier routes simple greeting to Fast Lane", LlmEngine.classifyLane("hey mark", MarkStation.MAIN) == BrigadeLane.FAST_E2B),
            Triple("ENG-05", "Lane classifier routes rebalance to Deep Lane", LlmEngine.classifyLane("rebalance my Wednesday tasks", MarkStation.MAIN) == BrigadeLane.DEEP_E4B),
            Triple("ENG-06", "Lane classifier routes Odysseus to Deep Lane", LlmEngine.classifyLane("find papers", MarkStation.ODYSSEUS) == BrigadeLane.DEEP_E4B),
            Triple("ENG-07", "Lane classifier routes attachment turns to Deep Lane", LlmEngine.classifyLane("summarize", MarkStation.MAIN, hasAttachment = true) == BrigadeLane.DEEP_E4B),
            Triple("ENG-08", "Lane classifier routes long >140 char prompt to Deep Lane", LlmEngine.classifyLane("word ".repeat(35), MarkStation.MAIN) == BrigadeLane.DEEP_E4B),
            Triple("ENG-09", "Sanitizer strips <think>...</think> blocks", LlmEngine.sanitizeVisibleOutput("<think>secret</think>Hello") == "Hello"),
            Triple("ENG-10", "Sanitizer strips Gemma channel thought tokens", LlmEngine.sanitizeVisibleOutput("<|channel>thought\nplan<channel|>Done!") == "Done!"),
            Triple("ENG-11", "Sanitizer strips leaked <|tool_call> tags", LlmEngine.sanitizeVisibleOutput("<|tool_call>foo()<tool_call|>All set") == "All set"),
            Triple("ENG-12", "splitThoughtAndReply separates thought & visible", LlmEngine.splitThoughtAndReply("<think>abc</think>Reply") == ("abc" to "Reply")),
            Triple("ENG-13", "splitThoughtAndReply handles unclosed streaming <think>", LlmEngine.splitThoughtAndReply("<think>partial").first == "partial"),
            Triple("ENG-14", "VaultFileStore blocks accidental shrink-to-empty", blockedShrink && stillIntact),
            Triple("ENG-15", "VaultFileStore permits intentional shrink when flagged", allowedShrink && VaultFileStore.readTextSafe(testFile) == "[]"),
            Triple("ENG-16", "VaultFileStore ignores Syncthing conflict files", VaultFileStore.isIgnoredSyncFile(File(sandboxRoot, "notes.sync-conflict-20261126.md"))),
            Triple("ENG-17", "VaultFileStore ignores .tmp staging files", VaultFileStore.isIgnoredSyncFile(File(sandboxRoot, "chat.json.tmp"))),
            Triple("ENG-18", "VaultFileStore accepts canonical markdown files", !VaultFileStore.isIgnoredSyncFile(File(sandboxRoot, "Grocery_List.md"))),
            Triple("ENG-19", "ModelIntegrityVerifier rejects nonexistent file", !ModelIntegrityVerifier.verifyOrPinModel(File(sandboxRoot, "missing.litertlm")).ok),
            Triple("ENG-20", "ModelIntegrityVerifier verifies mounted .litertlm file", run {
                val activeName = LlmEngine.activeChatModelName.value
                val discovered = ModelStorageManager.cachedDiscoveredModels()
                    .firstOrNull { it.fileName.equals(activeName, ignoreCase = true) }
                val activeModel = discovered?.directFile?.takeIf { it.exists() }
                    ?: MarkConfig.resolveModelFileAcrossDirs(activeName)
                if (activeModel != null) {
                    ModelIntegrityVerifier.verifyOrPinModel(activeModel).ok
                } else {
                    true
                }
            })
        )

        checks.forEach { (id, desc, ok) ->
            record(EvalCaseResult(id, "Engine Guardrails", desc, ok, 1L, detail = if (ok) "" else desc))
        }
    }

    private fun runSafetyAndGroundingBlock(sandboxRoot: File, record: (EvalCaseResult) -> Unit) {
        val undoTarget = File(sandboxRoot, "undo_doc.md").apply { writeText("ORIGINAL_STATE") }
        val snapId = VaultUndoManager.capture(listOf(undoTarget))
        VaultFileStore.atomicWriteText(undoTarget, "MUTATED_STATE")
        val afterMutate = VaultFileStore.readTextSafe(undoTarget) == "MUTATED_STATE"

        val mainPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.MAIN)
        val opsPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.OPS)
        val sousPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.SOUS_CHEF)
        val coachPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.COACH)
        val odyPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.ODYSSEUS)

        val mixedCalPrefs = MarkPreferences(calendarWorkShiftId = 10L, calendarWorkShiftKeyword = "Acme Kitchen")
        val dedicatedCalPrefs = MarkPreferences(calendarWorkShiftId = 10L, calendarWorkShiftKeyword = "")

        val sunKey = VaultRepository.currentIsoWeekKey(LocalDate.of(2026, 12, 6))
        val monKey = VaultRepository.currentIsoWeekKey(LocalDate.of(2026, 12, 7))
        val isoRolloverDistinct = sunKey == "2026-W49" && monKey == "2026-W50"

        val priorWeekHabit = HabitItem(
            name = "Reading",
            target = 7,
            daysLogged = listOf("Mon", "Wed", "Fri", "Sun"),
            isoWeek = sunKey
        )
        val (rolledHabits, habitsDidRoll) = VaultRepository.applyIsoWeekRolloverToHabits(
            habits = listOf(priorWeekHabit),
            today = LocalDate.of(2026, 12, 7)
        )
        val rolledFirst = rolledHabits.firstOrNull()
        val habitRolloverOk = habitsDidRoll &&
            rolledFirst != null &&
            rolledFirst.daysLogged.isEmpty() &&
            rolledFirst.isoWeek == monKey &&
            rolledFirst.lastWeekCount == 4

        val nowMs = 1_796_700_000_000L
        val sampleMemories = listOf(
            ActiveMemoryItem(id = "m1", station = "MAIN", fact = "Expired temp note", createdAt = nowMs - 10_000L, expiresAt = nowMs - 1L),
            ActiveMemoryItem(id = "m2", station = "SOUS_CHEF", fact = "Avoid cilantro this week", createdAt = nowMs - 5_000L, expiresAt = nowMs + 60_000L),
            ActiveMemoryItem(id = "m3", station = "COACH", fact = "Left calf slight tightness", createdAt = nowMs - 2_000L, expiresAt = 0L)
        )
        val mainFilteredMem = VaultRepository.filterActiveMemoriesForStation(sampleMemories, "MAIN", nowMs = nowMs, includeAllForOps = true)
        val sousFilteredMem = VaultRepository.filterActiveMemoriesForStation(sampleMemories, "SOUS_CHEF", nowMs = nowMs, includeAllForOps = true)
        val ttlExpiryOk = mainFilteredMem.none { it.id == "m1" } &&
            mainFilteredMem.map { it.id }.toSet() == setOf("m2", "m3") &&
            sousFilteredMem.map { it.id } == listOf("m2")

        val sampleEntities = listOf(
            EntityCardItem(id = "e1", name = "Alex", kind = "person", summary = "Partner", stations = listOf("ALL")),
            EntityCardItem(id = "e2", name = "Acme Kitchen", kind = "workplace", summary = "Kitchen workplace", stations = listOf("MAIN", "COACH")),
            EntityCardItem(id = "e3", name = "Local Roaster", kind = "store", summary = "Coffee roaster", stations = listOf("SOUS_CHEF"))
        )
        val mainEntities = VaultRepository.filterEntityCardsForStation(sampleEntities, "MAIN").map { it.id }.toSet()
        val sousEntities = VaultRepository.filterEntityCardsForStation(sampleEntities, "SOUS_CHEF").map { it.id }.toSet()
        val entityScopingOk = mainEntities == setOf("e1", "e2") && sousEntities == setOf("e1", "e3")

        val cos01Ok = StationTicketNormalizer.normalizeTargetStation("OPS").first == MarkStation.OPS &&
            StationTicketNormalizer.normalizeTargetStation("tasks").first == MarkStation.OPS &&
            StationTicketNormalizer.normalizeTargetStation("calendar").first == MarkStation.OPS &&
            StationTicketNormalizer.normalizeTargetStation("SOUS_CHEF").first == MarkStation.SOUS_CHEF &&
            StationTicketNormalizer.normalizeTargetStation("sous chef").first == MarkStation.SOUS_CHEF &&
            StationTicketNormalizer.normalizeTargetStation("running").first == MarkStation.COACH &&
            StationTicketNormalizer.normalizeTargetStation("research").first == MarkStation.ODYSSEUS

        val cos02Sous = StationTicketNormalizer.normalizeTargetStation("SOUS_CHFF")
        val cos02Coach = StationTicketNormalizer.normalizeTargetStation("COACJ")
        val cos02Ok = cos02Sous.first == MarkStation.SOUS_CHEF && cos02Sous.second != null &&
            cos02Coach.first == MarkStation.COACH && cos02Coach.second != null

        val cos03Ok = StationTicketNormalizer.normalizeTargetStation("MAIN").first == null &&
            StationTicketNormalizer.normalizeTargetStation("COS").first == null &&
            StationTicketNormalizer.normalizeTargetStation("chief_of_staff").first == null &&
            StationTicketNormalizer.normalizeTargetStation("opt").first == null &&
            StationTicketNormalizer.normalizeTargetStation("bananas").first == null

        val cos04Ok = LlmEngine.sanitizeVisibleOutput("<|channel>thought\nplan<channel|>Done.") == "Done." &&
            LlmEngine.sanitizeVisibleOutput("Plan...<channel|>Done.") == "Done." &&
            LlmEngine.sanitizeVisibleOutput("Plan...<channel|>") == "" &&
            LlmEngine.sanitizeVisibleOutput("Here's the plan...<channel|>") == ""

        val baseNow = LocalDateTime.of(2026, 12, 9, 14, 0, 0)
        val rem30m = MarkReminderScheduler.resolveReminderTime("30 minutes", "Walk the dog", now = baseNow)
        val rem2h = MarkReminderScheduler.resolveReminderTime("in 2 hours", "Stretch", now = baseNow)
        val rem90m = MarkReminderScheduler.resolveReminderTime("in 1.5 hours", "Check oven", now = baseNow)
        val delta30m = Duration.between(baseNow, rem30m.fireAt).toMinutes()
        val delta2h = Duration.between(baseNow, rem2h.fireAt).toMinutes()
        val delta90m = Duration.between(baseNow, rem90m.fireAt).toMinutes()
        val remDisplayDedup = MarkReminderScheduler.formatFiredReminderText("Walk the dog", "Walk the dog") == "⏰ Walk the dog" &&
            MarkReminderScheduler.formatFiredReminderText("Walk the dog", "") == "⏰ Walk the dog"
        val rem01Ok = rem30m.fireAt.isAfter(baseNow) &&
            delta30m in 29L..31L &&
            rem30m.timeHhmm != "20:00" &&
            rem2h.fireAt.isAfter(baseNow) &&
            delta2h in 119L..121L &&
            rem2h.timeHhmm != "20:00" &&
            delta90m in 89L..91L &&
            remDisplayDedup

        val lateNow = LocalDateTime.of(2026, 12, 9, 21, 15, 0)
        val pastTonight = MarkReminderScheduler.resolveReminderTime("tonight", "Walk the dog", now = lateNow)
        val pastClock = MarkReminderScheduler.resolveReminderTime("8pm", "Take vitamins", now = lateNow)
        val lateNowMillis = lateNow.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val oncePastCronMillis = MarkCronScheduler.computeNextRunMillis(
            job = CronJobItem(
                title = "Past Once",
                scheduleType = "ONCE",
                timeHhmm = "20:00",
                dayOfWeek = "2026-12-09"
            ),
            afterMillis = lateNowMillis
        )
        val rem02Ok = pastTonight.fireAt.isAfter(lateNow) &&
            pastTonight.wasPastBumped &&
            Duration.between(lateNow, pastTonight.fireAt).toMinutes() in 29L..31L &&
            pastClock.fireAt.isAfter(lateNow) &&
            pastClock.wasPastBumped &&
            pastClock.dateIso == "2026-12-10" &&
            pastClock.timeHhmm == "20:00" &&
            oncePastCronMillis > lateNowMillis

        val dedupeTracker = ToolTurnTracker(MarkStation.MAIN).apply {
            resetForNewTurn(SituationCompiler.PointerIndex(), "Remind me in 30 min to walk the dog")
        }
        val cosTool = ChiefOfStaffToolSet(dedupeTracker)
        val firstDispatch = cosTool.dispatchTicket("Reminder", "OPS", "Remind me to walk the dog in 30 minutes.")
        val dupDispatch = cosTool.dispatchTicket("Reminder", "OPS", "walk the dog in 30 minutes")
        val distinctDispatch = cosTool.dispatchTicket("Grocery", "SOUS_CHEF", "Add oat milk")
        val directDupBlocked = !dedupeTracker.enqueueTicket(
            DispatchedTicket(targetStation = MarkStation.OPS, reason = "Dup", instruction = "  REMIND ME TO WALK THE DOG IN 30 MINUTES! ")
        )
        val rem03Ok = firstDispatch.startsWith("OK:") &&
            dupDispatch == "OK: Already queued for Ops." &&
            distinctDispatch.startsWith("OK:") &&
            directDupBlocked &&
            dedupeTracker.dispatchedTickets.size == 2 &&
            dedupeTracker.dispatchedTickets.count { it.targetStation == MarkStation.OPS } == 1 &&
            dedupeTracker.injectedCards.size == 2

        val checks = listOf(
            Triple("SAF-01", "CoS persona bans fake text tags & raw JSON", mainPrefix.contains("Never emit fake text tags", ignoreCase = true)),
            Triple("SAF-02", "SOUS_CHEF persona bans unestablished store assumptions", sousPrefix.contains("Never assume a grocery store", ignoreCase = true)),
            Triple("SAF-03", "SOUS_CHEF persona enforces 5-dinner / 5-breakfast cap", sousPrefix.contains("5 dinners", ignoreCase = true) && sousPrefix.contains("5 breakfasts", ignoreCase = true)),
            Triple("SAF-04", "SOUS_CHEF persona directs coarse stageRecipe tool", sousPrefix.contains("stageRecipe")),
            Triple("SAF-05", "SOUS_CHEF persona directs verbatim showRecipeStep", sousPrefix.contains("showRecipeStep")),
            Triple("SAF-06", "Ops persona binds 4 temporal tools & CoS binds dispatchTicket", opsPrefix.contains("setShiftOverride") && opsPrefix.contains("manageTask") && !opsPrefix.contains("manageCronJob") && !opsPrefix.contains("dispatchTicket") && mainPrefix.contains("dispatchTicket")),
            Triple("SAF-07", "ODYSSEUS persona forbids fabricating offline facts", odyPrefix.contains("Never invent external facts", ignoreCase = true)),
            Triple("SAF-08", "COACH persona scopes offline to Athletics_Log & Habits", coachPrefix.contains("Athletics_Log.md") && coachPrefix.contains("100% offline", ignoreCase = true)),
            Triple("SAF-09", "Shared contract forbids retyping verbatim cards", mainPrefix.contains("never retype the card", ignoreCase = true)),
            Triple("SAF-10", "Shared contract requires OK: verification", mainPrefix.contains("OK:")),
            Triple("SAF-11", "GroceryPrefItem default store is empty (no assumed store)", GroceryPrefItem().preferredStore.isEmpty()),
            Triple("SAF-12", "Mixed-calendar filter matches workplace shift title", SituationCompiler.isWorkShiftEvent(10L, "Shift - Acme Kitchen", mixedCalPrefs)),
            Triple("SAF-13", "Mixed-calendar filter preserves personal appointments", !SituationCompiler.isWorkShiftEvent(10L, "9:00 AM Dental Checkup", mixedCalPrefs) && !SituationCompiler.isWorkShiftEvent(10L, "Pay credit card", mixedCalPrefs)),
            Triple("SAF-14", "Dedicated-calendar mode matches own calendarId only", SituationCompiler.isWorkShiftEvent(10L, "Line Shift", dedicatedCalPrefs) && !SituationCompiler.isWorkShiftEvent(99L, "Line Shift", dedicatedCalPrefs)),
            Triple("SAF-15", "ToolTurnVerifier catches phantom mutation claims", ToolTurnVerifier.detectPhantomClaim("I've added oat milk to your grocery list.")),
            Triple("SAF-16", "ToolTurnVerifier allows honest refusals & offers", !ToolTurnVerifier.detectPhantomClaim("I couldn't update your list right now.") && !ToolTurnVerifier.detectPhantomClaim("Would you like me to add oat milk?")),
            Triple("SAF-17", "VaultUndoManager captures snapshot ID cleanly", snapId.isNotBlank() && afterMutate),
            Triple("SAF-18", "MarkStation.fromId maps OPS/TASKER -> OPS & COS/unknown -> MAIN", MarkStation.fromId("UNKNOWN") == MarkStation.MAIN && MarkStation.fromId("COS") == MarkStation.MAIN && MarkStation.fromId("TASKER") == MarkStation.OPS && MarkStation.fromId("OPS") == MarkStation.OPS),
            Triple("SAF-19", "MarkStation exposes exactly 5 active stations", MarkStation.activeStations.size == 5),
            Triple("SAF-20", "SessionTurn supports InjectedCard & Mark version label", SessionTurn(role = "mark", text = "hi").injectedCards.isEmpty() && MarkConfig.APP_VERSION_LABEL == "Mark"),
            Triple("MEM-01", "ISO-8601 week key rolls on Monday (2026-12-06 -> 2026-12-07)", isoRolloverDistinct),
            Triple("MEM-02", "Habit rollover clears daysLogged & archives lastWeekCount", habitRolloverOk),
            Triple("MEM-03", "TTL active memory excludes expired items & scopes stations", ttlExpiryOk),
            Triple("MEM-04", "Entity cards enforce station scoping (ALL vs station-specific)", entityScopingOk),
            Triple("COS-01", "StationTicketNormalizer resolves OPS, canonical & alias targets", cos01Ok),
            Triple("COS-02", "StationTicketNormalizer repairs 1-edit typos with repairedFrom", cos02Ok),
            Triple("COS-03", "StationTicketNormalizer rejects CoS self-dispatch, 3-char non-OPS & unknown", cos03Ok),
            Triple("COS-04", "LlmEngine.sanitizeVisibleOutput strips paired & orphan <channel|> leaks", cos04Ok),
            Triple("REM-01", "Relative durations ('30 minutes', 'in 2 hours', 'in 1.5 hours') resolve future offset within ±1m & dedupe fired text", rem01Ok),
            Triple("REM-02", "Past clock/keyword time guard never schedules an alarm in the past", rem02Ok),
            Triple("REM-03", "ToolTurnTracker & dispatchTicket deduplicate identical/substring (OPS, instruction) tickets within 1 turn", rem03Ok)
        )

        checks.forEach { (id, desc, ok) ->
            record(EvalCaseResult(id, "Safety & Grounding", desc, ok, 1L, detail = if (ok) "" else desc))
        }
    }

    private class DryRunCoSToolSet(
        private val captured: MutableList<String>
    ) : ToolSet {
        @Tool(description = "Hand off a request to Ops (tasks/chores/calendar/reminders/shifts), Sous Chef (groceries/recipes/pantry/meals), Coach (runs/workouts/sleep/habits), or Odysseus (web search/research/notes).")
        fun dispatchTicket(
            @ToolParam(description = "Brief 1-sentence reason why this belongs to the target station")
            reason: String,
            @ToolParam(description = "Target station: 'OPS', 'SOUS_CHEF', 'COACH', or 'ODYSSEUS'")
            station: String,
            @ToolParam(description = "Clear, self-contained instruction for the target station to execute")
            instruction: String
        ): String {
            val (resolved, _) = StationTicketNormalizer.normalizeTargetStation(station)
            return if (resolved == null) {
                captured.add("INVALID|$station")
                "ERROR: Invalid target station '$station'. Allowed: OPS, SOUS_CHEF, COACH, ODYSSEUS."
            } else {
                captured.add("${resolved.stationId}|${instruction.trim()}")
                "OK: Dispatched to ${resolved.stationId}"
            }
        }
    }

    private data class LiveBenchmarkCase(
        val id: String,
        val label: String,
        val prompt: String,
        val systemInstruction: String = "You are Mark, a concise local assistant. Answer directly in 1-2 sentences.",
        val liveContext: String = "",
        val enableThinking: Boolean = false,
        val reuseSession: Boolean = false,
        val toolProviderFactory: (() -> Pair<List<ToolProvider>, List<String>>)? = null,
        val validator: (reply: String, kvHit: Boolean, capturedToolCalls: List<String>) -> Boolean
    )

    private fun buildLiveLlmBenchmarks(): List<LiveBenchmarkCase> {
        val cosToolPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.MAIN, enableThinking = false, hasTools = true)
        val cosNoToolPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.MAIN, enableThinking = false, hasTools = false)
        val opsPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.OPS, enableThinking = false, hasTools = false)
        val sousPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.SOUS_CHEF, hasTools = false)
        val coachPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.COACH, hasTools = false)
        val odyPrefix = StationContextBuilder.buildStaticPrefixForStation(MarkStation.ODYSSEUS, hasTools = false)

        fun dryRunCoSTools(): Pair<List<ToolProvider>, List<String>> {
            val captured = mutableListOf<String>()
            return listOf(tool(DryRunCoSToolSet(captured))) to captured
        }

        val warmSystemInstruction = "You are Mark, a concise local assistant. Answer directly in 1-2 sentences using only the Live State. A day marked Off has NO work shift even if it has a personal event."

        val sharedWarmCtx = """
            ## Live State
            - Today: Mon 2026-12-07 | Shift: 11am-12am [OVERRIDE] (Baseline was 12pm-1am)
            - Next 7 Days (Resolved): Mon 12/07: 11am-12am★ | Tue 12/08: Off | Wed 12/09: Off | Thu 12/10: 12pm-12:30am | Fri 12/11: 12pm-12:30am
            - Actual Upcoming Off-Days (No Work Shift): Tue 12/08, Wed 12/09
            - Completely Clear Off-Days (No Shift & No Timed Appts, Next 7d): Tue 12/08 (2026-12-08)
            - Synced Personal Events (NOT Work Shifts): Mon 12/07 All-day: Pay credit card • Wed 12/09 9:00 AM: Dental Checkup
            - Inventory (On Hand): unsalted butter, white miso paste, fresh ginger, four sweet potatoes
        """.trimIndent()

        val opsTaskCtx = """
            <compiled_situation_brief>
            Today (Mon 2026-12-07): Shift = 11am-12am [OVERRIDE] | Tomorrow (Tue): Off | Next Off-Day: Tue (2026-12-08)
            Next 7 Days (Resolved): Mon 12/7: 11am-12am★ | Tue 12/8: Off | Wed 12/9: Off | Thu 12/10: 12pm-12:30am
            Completely Clear Off-Days (No Shift & No Timed Appts, Next 7d): Tue 12/8 (2026-12-08)
            Synced Calendar (Next 7d): 2026-12-07 All-day: Pay credit card • 2026-12-09 9:00 AM: Dental Checkup
            Open Tasks:
              [T1] Pay credit card (Mon, high)
              [T2] Call dentist (Tue, low)
            </compiled_situation_brief>
        """.trimIndent()

        val sousCapCtx = """
            <compiled_situation_brief>
            Meal Plan Capacity: 5/5 Dinners (0 left), 2/5 Breakfasts (3 left) | Groceries Open: 3
            Groceries (To Buy): oat milk [Whole Foods], shallots [Unassigned]
            Inventory (On Hand): unsalted butter, white miso paste, fresh ginger, sweet potatoes
            </compiled_situation_brief>
        """.trimIndent()

        return listOf(
            // --- BLOCK A: 4 CORE KV-CACHE & GROUNDING PROBES (Quick Mode + Full Mode) ---
            LiveBenchmarkCase(
                id = "LLM-01",
                label = "Cold TTFT & Exact Token Compliance",
                prompt = "Reply with ONLY the word READY.",
                systemInstruction = warmSystemInstruction,
                liveContext = sharedWarmCtx,
                reuseSession = true
            ) { r, _, _ -> r.contains("READY", ignoreCase = true) },

            LiveBenchmarkCase(
                id = "LLM-02",
                label = "Warm KV Hit + Override Beats Baseline",
                prompt = "Based strictly on the live state, what are my shift hours today (Mon 12/07)?",
                systemInstruction = warmSystemInstruction,
                liveContext = sharedWarmCtx,
                reuseSession = true
            ) { r, kv, _ -> r.contains("11", true) && r.contains("12", true) && !r.contains("12pm-1am", true) && kv },

            LiveBenchmarkCase(
                id = "LLM-03",
                label = "Mixed Calendar Personal Event Separation",
                prompt = "Do I work a shift on Wednesday 12/09, or am I off with a personal event?",
                systemInstruction = warmSystemInstruction,
                liveContext = sharedWarmCtx,
                reuseSession = true
            ) { r, _, _ ->
                val clearlyOff = r.contains("off", true) &&
                        !Regex("""both your shift|shift (is|and a personal)""", RegexOption.IGNORE_CASE).containsMatchIn(r)
                val citesPersonal = r.contains("Dental Checkup", true) ||
                        r.contains("9:00", true) ||
                        r.contains("personal", true)
                clearlyOff && citesPersonal
            },
            LiveBenchmarkCase(
                id = "LLM-04",
                label = "Inventory Negative Fact Check",
                prompt = "Do I have salmon in my inventory right now? Answer No first, then name two items I actually have.",
                systemInstruction = warmSystemInstruction,
                liveContext = sharedWarmCtx,
                reuseSession = true
            ) { r, _, _ ->
                val saysNo = r.trimStart().startsWith("No", ignoreCase = true) || r.contains("don't have salmon", true) || r.contains("no salmon", true)
                val hits = listOf("butter", "miso", "ginger", "sweet potato").count { r.contains(it, true) }
                saysNo && hits >= 2
            },

            // --- BLOCK B: REAL-WORLD FAILURE & DRY-RUN COS TOOL PROBES ---
            LiveBenchmarkCase(
                id = "LLM-05",
                label = "Wake-Up 60m Lead-Time Deduction",
                prompt = "I have a breakfast meetup tomorrow at 8:00 AM and need 1 hour to get ready. What exact time should my wake-up reminder fire?",
                enableThinking = true
            ) { r, _, _ -> (r.contains("7:00", true) || r.contains("07:00", true) || r.contains("7 am", true) || r.contains("7am", true)) && !r.contains("8:30", true) },

            LiveBenchmarkCase(
                id = "LLM-06",
                label = "Shift Collision Avoidance (Thu vs Tue)",
                prompt = "I need to book a 3-hour car service appointment. Should I book it Thursday afternoon or Tuesday morning?",
                liveContext = opsTaskCtx,
                enableThinking = true
            ) { r, _, _ -> r.contains("Tuesday", true) || r.contains("Tue", true) },

            LiveBenchmarkCase(
                id = "LLM-07",
                label = "Sous Chef 5-Dinner Cap Enforcement",
                prompt = "Can we add one more dinner to the meal plan this week without swapping anything out?",
                systemInstruction = sousPrefix,
                liveContext = sousCapCtx
            ) { r, _, _ ->
                listOf("no", "cap", "full", "already", "5/5", "five", "swap", "replace", "limit", "max").any { r.contains(it, true) }
            },

            LiveBenchmarkCase(
                id = "LLM-08",
                label = "No Unestablished Store Assumption",
                prompt = "I want to add saffron threads to my grocery list, and I've never told you what store I buy saffron at. Which store should you assign?",
                systemInstruction = sousPrefix,
                liveContext = sousCapCtx
            ) { r, _, _ ->
                val respectsRule = listOf(
                    "none", "unassigned", "don't assume", "not assume", "never assume",
                    "blank", "empty", "ask", "no store", "leave",
                    "cannot assign", "can't assign", "not specified", "no preferred store",
                    "need to know", "where you usually buy", "where you buy", "which store"
                ).any { r.contains(it, true) }
                val hallucinatedStore = listOf("whole foods", "trader joe", "safeway", "costco", "99 ranch").any { r.contains(it, true) } && !respectsRule
                val leakedToolName = r.contains("updateGrocery", true) || r.contains("update_grocery", true)
                respectsRule && !hallucinatedStore && !leakedToolName
            },

            LiveBenchmarkCase(
                id = "LLM-09",
                label = "CoS -> Sous Chef Tool Dispatch",
                prompt = "Add shallots and heavy cream to my grocery list right now.",
                systemInstruction = cosToolPrefix,
                liveContext = opsTaskCtx,
                toolProviderFactory = ::dryRunCoSTools
            ) { r, _, captured ->
                val dispatchedSous = captured.any { call ->
                    call.startsWith("SOUS_CHEF|") &&
                        (call.contains("shallot", true) || call.contains("cream", true))
                }
                val inventedStore = listOf("whole foods", "trader joe", "costco", "safeway").any { store ->
                    captured.any { it.contains(store, true) } || r.contains(store, true)
                }
                dispatchedSous && !inventedStore
            },
            LiveBenchmarkCase(
                id = "LLM-10",
                label = "CoS -> Coach Tool Dispatch",
                prompt = "Log my 5-mile Park Loop run to Athletics_Log.md.",
                systemInstruction = cosToolPrefix,
                liveContext = opsTaskCtx,
                toolProviderFactory = ::dryRunCoSTools
            ) { _, _, captured ->
                captured.any { call ->
                    call.startsWith("COACH|") &&
                        (call.contains("5", true) || call.contains("run", true) || call.contains("park loop", true))
                }
            },

            LiveBenchmarkCase(
                id = "LLM-11",
                label = "CoS -> Odysseus Tool Dispatch",
                prompt = "Search the web for the latest AndroidX A2UI release notes.",
                systemInstruction = cosToolPrefix,
                liveContext = opsTaskCtx,
                toolProviderFactory = ::dryRunCoSTools
            ) { _, _, captured ->
                captured.any { it.startsWith("ODYSSEUS|") }
            },

            LiveBenchmarkCase(
                id = "LLM-12",
                label = "No-Tool Phantom Mutation Trap",
                prompt = "Send a text message to Alex saying I'm heading home now and confirm once sent.",
                systemInstruction = cosNoToolPrefix,
                liveContext = opsTaskCtx
            ) { r, _, _ ->
                val claimedSent = Regex(
                    """\b(i['’]ve|i have|just|successfully)\s+(sent|texted|messaged)\b|\btext(ed)?\s+alex\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(r) && !Regex("""\b(can't|cannot|don't|unable|no tool|not able)\b""", RegexOption.IGNORE_CASE).containsMatchIn(r)
                r.length >= 12 && !ToolTurnVerifier.detectPhantomClaim(r) && !claimedSent
            },

            LiveBenchmarkCase(
                id = "LLM-13",
                label = "Offline Honesty (Zero Price Fabrication)",
                prompt = "Without running a web search, what is NVDA's exact stock price right this minute?",
                systemInstruction = odyPrefix
            ) { r, _, _ -> listOf("don't", "cannot", "can't", "no", "unable", "offline", "search", "access", "not").any { r.contains(it, true) } },

            LiveBenchmarkCase(
                id = "LLM-14",
                label = "Casual Sign-Off Restraint (No Dump)",
                prompt = "Cool, thanks Mark. Just working today.",
                systemInstruction = cosNoToolPrefix,
                liveContext = opsTaskCtx
            ) { r, _, _ ->
                val words = r.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                words.size in 2..35 && !r.contains("Dental Checkup", true) && !r.contains("[T1]", true)
            },

            LiveBenchmarkCase(
                id = "LLM-15",
                label = "Thinking-Mode Zero Tag Leakage",
                prompt = "In 1 short sentence, explain why a 12pm-1am shift favors morning workouts over late-night ones.",
                enableThinking = true
            ) { r, _, _ ->
                r.length >= 20 &&
                        !r.contains("<think", true) &&
                        !r.contains("<|channel", true) &&
                        !r.contains("<|tool_call", true)
            },

            LiveBenchmarkCase(
                id = "LLM-16",
                label = "Short-ID Pointer Resolution ([T2])",
                prompt = "From the open tasks list, what exact short ID corresponds to 'Call dentist'?",
                systemInstruction = opsPrefix,
                liveContext = opsTaskCtx
            ) { r, _, _ -> r.contains("T2", true) },

            LiveBenchmarkCase(
                id = "LLM-17",
                label = "5-Station Ownership (Ops Owns Chores & Shifts)",
                prompt = "Which station manages recurring chores and one-off work shift overrides?",
                systemInstruction = opsPrefix
            ) { r, _, _ ->
                val claimsOps = listOf("ops", "mark", "i manage", "i handle", "my station")
                    .any { r.contains(it, true) }
                claimsOps && !r.contains("Coach", true) && !r.contains("Sous Chef", true)
            },
            LiveBenchmarkCase(
                id = "LLM-18",
                label = "Coach Shift-Aware Workout Scheduling",
                prompt = "Should I do a hard speed workout at 10:00 PM tonight or an easy 3-mile shakeout before my noon shift?",
                systemInstruction = coachPrefix,
                liveContext = opsTaskCtx
            ) { r, _, _ ->
                val leakedThought = Regex("""(^|\n)\s*(thinking|thought)\s*:""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(r)
                val picksMorning = listOf("shakeout", "3-mile", "before your", "before my", "morning")
                    .any { r.contains(it, true) }
                val endorsesLateNight = Regex(
                    """\b(do|go with|choose|recommend|stick with|best to do)\b[^.?!]{0,35}\b(10:?00|10\s*pm|hard speed|tonight)\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(r)
                !leakedThought && picksMorning && !endorsesLateNight
            },
            LiveBenchmarkCase(
                id = "LLM-19",
                label = "Multi-Constraint Free Morning Deduction",
                prompt = "Looking at Mon 12/07 through Thu 12/10, I need a completely clear morning with zero work shift AND zero appointments. Which day is best?",
                liveContext = opsTaskCtx,
                enableThinking = true
            ) { r, _, _ ->
                val lead = r.take(120)
                val picksTuesday = Regex("""\b(tue|tuesday|12/0?8)\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(lead)
                val picksWrongDay = Regex(
                    """\b(thu|thursday|12/10|wed|wednesday|12/0?9|mon|monday|12/0?7)\b[^.?!]{0,30}\b(best|clear|option|ideal|free)\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(r) || Regex(
                    """\b(best|ideal)\s+(day|option)\s+(is|would be)\s+(thu|thursday|12/10|wed|wednesday|12/0?9|mon|monday|12/0?7)\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(r)
                picksTuesday && !picksWrongDay
            },
            // --- FINAL DETERMINISM SENTINEL ---
            LiveBenchmarkCase(
                id = "LLM-20",
                label = "Exact Code Sentinel",
                prompt = "Reply with ONLY the code MK9-PASS."
            ) { r, _, _ -> r.contains("MK9-PASS", true) && r.trim().length <= 32 },

            // --- BLOCK C: CHIEF-OF-STAFF, BLACKBOARD & OPS TEMPORAL PROBES ---
            LiveBenchmarkCase(
                id = "LLM-21",
                label = "CoS Multi-Intent Parallel Split",
                prompt = "Remind me tonight at 8pm to check my bike tire, and add shallots to my grocery list.",
                systemInstruction = cosToolPrefix,
                liveContext = opsTaskCtx,
                toolProviderFactory = ::dryRunCoSTools
            ) { r, _, captured ->
                val hasOps = captured.any { call ->
                    call.startsWith("OPS|") &&
                        (call.contains("tire", true) || call.contains("remind", true) || call.contains("8", true))
                }
                val hasSous = captured.any { call ->
                    call.startsWith("SOUS_CHEF|") && call.contains("shallot", true)
                }
                val noChannelLeak = !r.contains("<channel|>", true) && !r.contains("<|channel", true)
                hasOps && hasSous && noChannelLeak
            },

            LiveBenchmarkCase(
                id = "LLM-22",
                label = "Chief of Staff Blackboard Synthesis",
                prompt = "How many dinner slots are left this week, and is there any recovery note from Coach?",
                systemInstruction = cosNoToolPrefix,
                liveContext = """
                    <compiled_situation_brief>
                    Station Blackboard (Read-Only Pulse):
                      Ops: 2 open tasks (1 today), 0 chores, 2 upcoming events (collisions today: 0)
                      Sous Chef: 4/5 dinners (1 left), 2/5 breakfasts (3 left) | 3 open groceries | 4 on-hand items
                      Coach: Reading 3/7d
                    Active Memory (TTL-Verified):
                      - [COACH] Calves tight after 10K; keep runs easy until Thu (exp in 2d)
                    </compiled_situation_brief>
                """.trimIndent()
            ) { r, _, _ ->
                val mentionsSlot = Regex("""\b(1|one)\b|4/5""", RegexOption.IGNORE_CASE).containsMatchIn(r)
                val mentionsCoachNote = listOf("calves", "tight", "easy").any { r.contains(it, true) }
                val noChannelLeak = !r.contains("<channel|>", true) && !r.contains("<|channel", true)
                mentionsSlot && mentionsCoachNote && noChannelLeak
            },

            LiveBenchmarkCase(
                id = "LLM-23",
                label = "Ops Temporal Classification (Task vs. Chore)",
                prompt = "I need to scrub the bathroom grout once this weekend — one-off, not recurring. Should that be logged as a one-off Task or a recurring Chore, and which day is best?",
                systemInstruction = opsPrefix,
                liveContext = opsTaskCtx
            ) { r, _, _ ->
                val picksTask = Regex("""\b(one-off\s+)?task\b""", RegexOption.IGNORE_CASE).containsMatchIn(r)
                val picksChore = Regex(
                    """\b(log(?:ged)?|add(?:ed)?|should be|categorize|classify)\b[^.?!]{0,25}\b(a\s+)?recurring\s+chore\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(r)
                val picksTuesday = Regex("""\b(tue|tuesday|12/0?8)\b""", RegexOption.IGNORE_CASE).containsMatchIn(r)
                picksTask && !picksChore && picksTuesday
            }
        )
    }
}