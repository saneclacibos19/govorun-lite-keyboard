// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.suggestions

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.govorun.keyboard.BackspaceEditing

/**
 * The packed dictionaries are read through absolute offsets into one shared buffer. These tests load
 * the real assets, so a wrong offset or a packaging change fails here instead of on a device.
 */
class BundledDictionariesTest {
    private val assets = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .map { File(it, "src/main/assets/keyboard") }
        .firstOrNull(File::isDirectory)
        ?: throw IllegalStateException("Keyboard assets not found above ${System.getProperty("user.dir")}")

    private fun bytes(name: String) = File(assets, name).readBytes()
    private fun buffer(name: String) = ByteBuffer.wrap(bytes(name))

    private val lexicon by lazy {
        TypedLexicon(bytes("russian-suggestions.rup"), 'а'..'я').also { lexicon ->
            val index = buffer("russian-common-ids.bin")
            require(index.int == 0x43494431 && index.int == lexicon.size) { "Common ids header" }
            lexicon.prepareAutomaticCorrections(IntArray(index.int) { index.int })
        }
    }

    @Test
    fun theContextAnswersThePackedBigram() {
        val raw = buffer("russian-suggestions.ruc").order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(raw.getInt(44) > 0)
        val first = raw.getInt(52)
        val second = raw.getInt(56)
        val stored = raw.getInt(60)
        val context = RussianWordContext(buffer("russian-suggestions.ruc"), lexicon)
        assertEquals(stored.toLong(), context.count(first, second).toLong())
        assertEquals(stored.toLong(), (context.following(first)[second] ?: -1).toLong())
    }

    @Test
    fun everyPackedDecoderAcceptsItsAsset() {
        val context = RussianWordContext(buffer("russian-suggestions.ruc"), lexicon)
        RussianWordContext(buffer("russian-conversation.ruc"), lexicon, collectIncoming = false)
        RussianCaseCompletions(buffer("russian-case-forms.bin"), lexicon, context)
        RussianDialoguePredictions(buffer("russian-dialogue-predictions.bin"), lexicon)
        RussianLiteralForms(buffer("russian-literal-forms.bin"), lexicon)
        InitialOmissions(buffer("russian-initial-omissions.bin"))
    }

    @Test
    fun theCorrectionModelBindsToTheSameVocabulary() {
        val context = RussianWordContext(buffer("russian-suggestions.ruc"), lexicon)
        val conversation = RussianWordContext(buffer("russian-conversation.ruc"), lexicon, collectIncoming = false)
        val ranker = loadRussianCorrectionModel(lexicon, context, conversation,
            binary = { name -> buffer("russian-$name") },
            open = { name -> File(assets, "russian-$name").inputStream() })
        assertEquals(lexicon.size, ranker.dictionary.size)
        assertTrue(ranker.threshold.isFinite())
    }

    @Test
    fun theInitialOmissionRestoresThePackedWord() {
        val data = buffer("russian-initial-omissions.bin")
        val count = data.getInt(4)
        assertTrue(count > 0)
        val words = 8 + 4 * count
        val reference = data.getInt(8)
        val skip = reference and 15
        val start = words + (reference ushr 4)
        val length = data.get(start).toInt()
        val word = String(CharArray(length) { 'а' + data.get(start + 1 + it).toInt() })
        val typed = word.removeRange(skip, skip + 1)
        val evidence = BackspaceEditing.TypedEvidence(word = typed, neighbors = List<Char?>(typed.length) { null },
            history = emptyList(), taps = typed.map { listOf(TypedLexicon.TapOption(it, 0f)) })
        assertEquals(word, InitialOmissions(data).replacement(evidence))
    }
}
