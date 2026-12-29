package com.zeroagent.app

import com.zeroagent.app.SeaArtLora.Node
import com.zeroagent.app.SeaArtLora.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class SeaArtLoraTest {
    private val chrome = listOf(Node(-1, "seaart.ai/create/image", address = true), Node(-1, "", web = true))
    private val selector = chrome + Node(1, "Select LoRA", focused = true)
    private val option = Node(2, "LoRA: Rose", button = true)
    private val editor = chrome + Node(1, "Image creation editor", focused = true)
    private val group = Node(2, "Selected LoRA")
    private val chip = Node(3, "Rose", selected = true)
    private val applied = editor + group + chip
    private fun checkScreen(nodes: List<Node>, state: String = SeaArtLora.VERIFY,
                            attempt: Int = 8, name: String = "Rose", current: Boolean = true) =
        SeaArtLora.decide(state, name, nodes, attempt, current)

    @Test fun recoverAnAlreadyOpenSelectorWithoutClickingAgain() {
        assertEquals(Step.Click(3, SeaArtLora.VERIFY),
            SeaArtLora.decideAfterReturn(SeaArtLora.MENU, "Rose", selector + option, 1, true))
        assertEquals(Step.Verified,
            SeaArtLora.decideAfterReturn(SeaArtLora.MENU, "Rose", applied, 1, true))
        assertEquals(Step.Stop,
            SeaArtLora.decideAfterReturn(SeaArtLora.MENU, "Rose", selector + option, 8, false))
    }

    @Test fun mainReproduction() {
        val oldRows = listOf("Rose XL", "Rose")
        val clicked = oldRows.first { it.contains("Rose", true) }
        val accepted = true
        val oldState = if (accepted) "awaiting_editor" else "awaiting_lora_choice"
        assertEquals("Rose XL", clicked)
        assertEquals("awaiting_editor", oldState)
        assertEquals(Step.Stop, checkScreen(selector + option.copy(label = "LoRA: Rose XL") + option, SeaArtLora.CHOICE))
    }

    @Test fun rejectMixedDuplicateAndUnusableOptions() {
        for (other in listOf(option, Node(2, "Rose"), Node(2, "Model: Rose"), Node(2, "LoRA: rose"),
            option.copy(usable = false), Node(2, "Rose", editable = true))) {
            assertEquals(Step.Stop, checkScreen(selector + option + other, SeaArtLora.CHOICE))
        }
        for (bad in listOf(option.copy(button = false), option.copy(selected = true),
            option.copy(label = "Rose"), option.copy(usable = false), option.copy(label = "LoRA: rose"))) {
            assertEquals(Step.Stop, checkScreen(selector + bad, SeaArtLora.CHOICE))
        }
    }

    @Test fun acceptanceRequiresLaterProofAndGenerationRechecks() {
        assertEquals(Step.Click(3, SeaArtLora.CHOICE),
            checkScreen(editor + Node(2, "Select LoRA", button = true), SeaArtLora.MENU))
        val click = checkScreen(selector + option, SeaArtLora.CHOICE) as Step.Click
        assertEquals(Step.Click(3, SeaArtLora.VERIFY), click)
        for (i in 1..7) assertEquals(Step.Wait, checkScreen(selector + option, click.acceptedState, i))
        assertEquals(Step.Stop, checkScreen(selector + option, click.acceptedState))
        assertEquals(Step.Verified, checkScreen(applied, click.acceptedState))
        assertEquals(Step.Verified, checkScreen(applied, "awaiting_generate"))
        assertEquals(Step.Stop, checkScreen(editor, "awaiting_generate", 1))
    }

    @Test fun rejectBackgroundOtherRegionsAndScreenChanges() {
        for (screen in listOf(applied + Node(1, "Dialog"), applied + Node(2, "Search LoRA", editable = true),
            applied + chip, editor + group + chip.copy(parent = 2), editor + group + chip.copy(selected = false),
            editor + group + chip.copy(label = "Rose XL"), editor + group + chip.copy(usable = false),
            editor + group.copy(label = "Search results") + chip, applied.drop(1),
            applied.map { if (it.address) it.copy(label = "example.org/create/image") else it },
            applied.map { it.copy(focused = false) }, applied + Node(2, "ログイン"))) {
            assertEquals(Step.Stop, checkScreen(screen))
        }
    }

    @Test fun unrelatedFocusCannotAuthenticateBackgroundEditor() {
        val background = applied.map { it.copy(focused = false) }
        val field = Node(2, "Comment", editable = true, focused = true)
        assertEquals(Step.Stop, checkScreen(background + field))
        assertEquals(Step.Verified, checkScreen(background + field.copy(label = "Prompt")))
        assertEquals(Step.Stop, checkScreen(background + field.copy(label = "Prompt", parent = 3)))
    }

    @Test fun runDeadlineAndCancellation() {
        assertEquals(true, SeaArtLora.active(100, 900100, true))
        assertEquals(false, SeaArtLora.active(100, 900101, true))
        assertEquals(false, SeaArtLora.active(100, 101, false))
        assertEquals(false, SeaArtLora.active(100, 99, true))
    }

    @Test fun blankAndInterrupted() {
        assertEquals(Step.Skip, checkScreen(emptyList(), SeaArtLora.MENU, name = "  "))
        assertEquals(Step.Stop, checkScreen(selector + option, SeaArtLora.CHOICE, current = false))
        assertEquals(Step.Stop, checkScreen(applied, current = false))
        assertEquals(Step.Stop, checkScreen(applied, "awaiting_user_login"))
    }
}
