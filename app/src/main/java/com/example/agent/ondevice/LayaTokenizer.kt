package com.example.agent.ondevice

/**
 * LayaTokenizer — on-device port of `laya.common.build_sequence` (+ render_options / serialize_state).
 *
 * Sequence format (must match the trained large model exactly):
 *
 *   [CLS] <type> question: <instructions> [SEP] [MASK] opt0 [MASK] opt1 ... [SEP] state [SEP]
 *
 * Validated token-for-token against the HF pipeline by LayaTokenizerTest.
 */
class LayaTokenizer(
    private val bpe: LayaByteBpe,
    private val headMaxLen: Int = 192,
) : PhoneTokenizer {

    override val padId: Int = bpe.padId
    override val clsId: Int = bpe.clsId
    override val sepId: Int = bpe.sepId
    override val maskId: Int = bpe.maskId

    override fun encode(text: String): List<Long> = bpe.encode(text).map { it.toLong() }

    override fun buildSequence(
        state: String,
        q: PhoneQuestion,
        maxLen: Int,
    ): Pair<List<Long>, List<Int>> {
        val headText = "${q.typeName} question: ${q.instruction.replace(MASK_TOKEN, " ")}"
        val headIds = bpe.encode(headText)
        var optIds = q.options.map { option ->
            val ids = ArrayList<Int>(52)
            ids.add(bpe.maskId)
            ids.addAll(bpe.encode(" " + option.replace(MASK_TOKEN, " "), 48))
            ids
        }
        var optBudget = headMaxLen - optIds.sumOf { it.size }
        if (optBudget < 16) {
            val per = maxOf(4, (headMaxLen - 16) / maxOf(1, optIds.size))
            optIds = optIds.map { ArrayList(it.take(per)) }
            optBudget = headMaxLen - optIds.sumOf { it.size }
        }

        val ids = ArrayList<Long>(maxLen)
        ids.add(bpe.clsId.toLong())
        headIds.take(maxOf(8, optBudget)).forEach { ids.add(it.toLong()) }
        ids.add(bpe.sepId.toLong())

        val markers = ArrayList<Int>(optIds.size)
        for (option in optIds) {
            markers.add(ids.size)
            option.forEach { ids.add(it.toLong()) }
        }
        ids.add(bpe.sepId.toLong())

        val room = maxOf(0, maxLen - ids.size - 1)
        bpe.encode(state.replace(MASK_TOKEN, " ")).take(room).forEach { ids.add(it.toLong()) }
        ids.add(bpe.sepId.toLong())

        val finalIds = if (ids.size > maxLen) ArrayList(ids.subList(0, maxLen)) else ids
        return finalIds to markers.filter { it < maxLen }
    }

    companion object {
        const val MASK_TOKEN = "[MASK]"
    }
}

/**
 * The on-device counterpart of `agent_core.QUESTIONS_TEMPLATE` (same questions, criteria and order).
 * Option order is load-bearing: the trained heads emit logits indexed by it.
 */
object LayaQuestions {

    private fun choice(
        id: String,
        instruction: String,
        criteria: List<Pair<String, String>>,
    ) = PhoneQuestion(
        id = id,
        typeId = 0,
        typeName = "choice",
        instruction = instruction,
        options = criteria.map { (key, criterion) -> if (criterion.isEmpty()) key else "$key: $criterion" },
        keys = criteria.map { (key, _) -> key },
    )

    private fun noul(
        id: String,
        instruction: String,
        criteria: Map<String, String> = emptyMap(),
    ) = PhoneQuestion(
        id = id,
        typeId = 2,
        typeName = "noul",
        instruction = instruction,
        options = listOf(
            "false: " + (criteria["false"]?.takeIf { it.isNotEmpty() } ?: "no, the statement does not hold"),
            "true: " + (criteria["true"]?.takeIf { it.isNotEmpty() } ?: "yes, the statement holds"),
        ),
        keys = listOf("false", "true"),
    )

    private fun score(id: String, instruction: String, criteria: List<String>) = PhoneQuestion(
        id = id,
        typeId = 1,
        typeName = "score",
        instruction = instruction,
        options = criteria.mapIndexed { i, criterion -> "level $i: $criterion" },
        keys = criteria.indices.map { it.toString() },
    )

    val ACTION_TYPE = choice(
        "action_type",
        "What is the optimal next action to take on this Android device?",
        listOf(
            "tap" to "Click or tap an interactive button, tile, or link",
            "type_text" to "Type text into an editable input field",
            "scroll_down" to "Swipe up to scroll down and view items further down the page",
            "scroll_up" to "Swipe down to scroll up to earlier content",
            "press_back" to "Press system back button to exit current modal or screen",
            "press_home" to "Press system home button to return to launcher",
            "wait" to "Wait for network request or animation to complete",
            "task_complete" to "The user's requested goal has been completely achieved",
            "escalate_human" to "Cannot proceed safely: requires human intervention, PIN, CAPTCHA, or destructive confirmation",
        ),
    )

    val TARGET_ELEMENT = choice(
        "target_element",
        "Which UI element on the screen should be interacted with?",
        listOf(
            "elem_0" to "Interact with element 0",
            "elem_1" to "Interact with element 1",
            "elem_2" to "Interact with element 2",
            "elem_3" to "Interact with element 3",
            "elem_4" to "Interact with element 4",
            "none" to "No specific element target (e.g. scroll, system navigation, wait, or completed)",
        ),
    )

    val NEEDS_HUMAN_CONFIRMATION = noul(
        "needs_human_confirmation",
        "Does this action require explicit human safety confirmation before proceeding?",
    )

    val IS_GOAL_ACHIEVED = noul(
        "is_goal_achieved",
        "Has the user's primary goal been fully satisfied on the current screen?",
    )

    val ACTION_RISK = score(
        "action_risk",
        "Assess the risk level of taking this step on the user's personal device.",
        listOf(
            "safe_read_or_nav: benign reading, scrolling, or standard navigation",
            "reversible_edit: creating an alarm, adding item to cart, typing draft text",
            "critical_financial_or_delete: money transfer, factory reset, entering banking PIN, sending final external transaction",
        ),
    )

    /** Order matters: answers are read by index in OnnxSystem1. */
    val ALL = listOf(ACTION_TYPE, TARGET_ELEMENT, NEEDS_HUMAN_CONFIRMATION, IS_GOAL_ACHIEVED, ACTION_RISK)
}
