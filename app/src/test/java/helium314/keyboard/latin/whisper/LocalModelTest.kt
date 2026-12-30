// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.whisper

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalModelTest {
    private val content = "abc".toByteArray()
    private val file = ModelFile("abc.txt", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")

    private fun copy(bytes: ByteArray) = ByteArrayOutputStream().also { copyVerified(ByteArrayInputStream(bytes), it, file) {} }

    @Test fun everyFileIsPinned() {
        for (model in LocalModel.entries) {
            assertTrue(Regex("[0-9a-f]{40}").matches(model.revision), model.name)
            for (f in model.files) {
                assertTrue(Regex("[0-9a-f]{64}").matches(f.sha256), "${model.name} ${f.name}")
                assertTrue(model.url(f).startsWith("https://huggingface.co/") && model.revision in model.url(f))
            }
            listOf("encoder", "decoder", "joiner").forEach { assertTrue(model.graph(it).endsWith(".onnx")) }
            assertTrue(model.files.any { it.name == "tokens.txt" })
        }
    }

    @Test fun prefRoundTripAndFallback() {
        LocalModel.entries.forEach { assertEquals(it, LocalModel.fromPref(it.name.lowercase())) }
        assertEquals(LocalModel.ULTRA, LocalModel.fromPref("gone"))
        assertEquals(LocalModel.ULTRA, LocalModel.fromPref(null))
    }

    @Test fun exactFileIsAccepted() = assertContentEquals(content, copy(content).toByteArray())

    @Test fun tamperedOrLongerFileIsRefused() {
        assertFailsWith<ChecksumException> { copy("abd".toByteArray()) }
        assertFailsWith<ChecksumException> { copy("abcd".toByteArray()) }
    }

    @Test fun truncatedFileIsANetworkError() {
        assertFalse(assertFailsWith<IOException> { copy("ab".toByteArray()) } is ChecksumException)
    }
}
