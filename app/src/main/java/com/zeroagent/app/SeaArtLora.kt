package com.zeroagent.app

/** Conservative contract for a single Chrome accessibility snapshot. Indices never survive a pass. */
internal object SeaArtLora {
    const val MENU = "awaiting_lora_menu"
    const val CHOICE = "awaiting_lora_choice"
    const val VERIFY = "awaiting_lora_verification"
    const val EDITOR = "awaiting_editor"
    const val LIMIT = 8
    val guarded = setOf(MENU, CHOICE, VERIFY, EDITOR, "awaiting_prompt_confirmation", "awaiting_generate")

    data class Node(
        val parent: Int, val label: String, val usable: Boolean = true,
        val button: Boolean = false, val editable: Boolean = false,
        val selected: Boolean = false, val web: Boolean = false, val address: Boolean = false,
        val focused: Boolean = false
    )
    sealed interface Step {
        data class Click(val index: Int, val acceptedState: String) : Step
        data object Wait : Step
        data object Stop : Step
        data object Verified : Step
        data object Skip : Step
    }

    private val create = Regex("""(?:https://)?(?:www\.)?seaart\.ai/(?:[a-z]{2}/)?create/image/?(?:[?#].*)?""")
    private val editors = setOf("Image creation editor", "画像生成エディタ")
    private val selectors = setOf("Select LoRA", "LoRAを選択")
    private val applied = setOf("Selected LoRA", "選択済みLoRA")
    private val overlay = Regex("(?i)検索|\\bsearch\\b|dialog|ダイアログ|詳細|\\bdetails?\\b|ログイン|sign in|log in")

    fun active(since: Long, now: Long, sameRun: Boolean): Boolean =
        sameRun && since > 0 && now - since in 0..900_000L

    /** An already applied LoRA or open selector can be encountered after navigation recovery. */
    fun decideAfterReturn(state: String, request: String, nodes: List<Node>, attempt: Int, current: Boolean): Step {
        if (state in setOf(MENU, CHOICE)) {
            if (decide(VERIFY, request, nodes, attempt, current) == Step.Verified) return Step.Verified
            if (state == MENU) {
                val choice = decide(CHOICE, request, nodes, attempt, current)
                if (choice is Step.Click) return choice
            }
        }
        return decide(state, request, nodes, attempt, current)
    }

    fun decide(state: String, request: String, nodes: List<Node>, attempt: Int, current: Boolean): Step {
        if (!current || state !in guarded || attempt !in 1..LIMIT) return Step.Stop
        val name = request.trim()
        if (name.isEmpty()) return Step.Skip
        val missing = if (attempt < LIMIT && state in setOf(MENU, CHOICE, VERIFY))
            Step.Wait else Step.Stop
        val ids = nodes.indices
        val url = nodes.singleOrNull { it.address } ?: return Step.Stop
        if (!url.usable || url.focused || !create.matches(url.label)) return Step.Stop
        val web = ids.singleOrNull { nodes[it].web } ?: return Step.Stop
        fun children(id: Int) = ids.filter { nodes[it].parent == id }
        val panel = children(web).singleOrNull() ?: return missing
        val scope = nodes[panel]
        if (!nodes[web].usable || !scope.usable || scope.editable || scope.button) return Step.Stop
        // A focused search field or nested dialog can leave a stale editor visible behind it.
        val focus = ids.singleOrNull { nodes[it].focused } ?: return missing
        if (!nodes[focus].usable || (focus != panel && nodes[focus].parent != panel)) return missing
        if (nodes.any { !it.address && overlay.containsMatchIn(it.label) }) return missing
        if (focus != panel && state != CHOICE) {
            val field = nodes[focus]
            if (!field.editable || field.label !in setOf("Prompt", "プロンプト")) return missing
        }
        if (state == CHOICE) {
            if (scope.label !in selectors) return missing
            // Count even disabled, untyped and differently cased collisions before checking the role.
            val rows = children(panel)
            if (rows.any { nodes[it].editable || children(it).isNotEmpty() }) return Step.Stop
            val matches = rows.filter {
                nodes[it].label.removePrefix("LoRA: ").removePrefix("LoRA：").contains(name, true)
            }
            if (matches.isEmpty()) return missing
            val id = matches.singleOrNull() ?: return Step.Stop
            if (focus != panel && focus != id) return Step.Stop
            val option = nodes[id]
            return if (option.usable && option.button && !option.editable && !option.selected &&
                children(id).isEmpty() && option.label in setOf("LoRA: $name", "LoRA：$name"))
                Step.Click(id, VERIFY) else Step.Stop
        }
        if (scope.label !in editors || nodes.any { it.label in selectors && !it.button }) return missing
        val controls = children(panel)
        if (state == MENU) {
            val id = controls.singleOrNull { nodes[it].label in selectors } ?: return missing
            val control = nodes[id]
            return if (control.usable && control.button && !control.editable && children(id).isEmpty())
                Step.Click(id, CHOICE) else Step.Stop
        }
        val group = controls.singleOrNull { nodes[it].label in applied } ?: return missing
        if (!nodes[group].usable || nodes[group].editable || nodes[group].button) return Step.Stop
        val item = children(group).singleOrNull() ?: return missing
        val chip = nodes[item]
        return if (chip.usable && !chip.editable && chip.selected && chip.label == name &&
            children(item).isEmpty()) Step.Verified else missing
    }
}
