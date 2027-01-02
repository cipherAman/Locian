// SPDX-License-Identifier: Apache-2.0
package io.locian.data.repository

import io.locian.data.database.dao.DownloadedModelDao
import io.locian.data.database.entities.DownloadedModelEntity
import io.locian.data.network.ModelDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ModelRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val dao = Models()
    private val repo = ModelRepositoryImpl(dao, ModelDownloader())
    private val header = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        .put("GGUF".toByteArray()).putInt(3).putLong(1).putLong(1).array()

    @Test fun duplicateDisplayNamesNeverOverwriteExistingModels() = runBlocking {
        val existing = folder.newFile("model.gguf").apply { writeText("original") }
        val first = repo.importLocalModel("model.gguf", folder.root) { header.inputStream() }
        val second = repo.importLocalModel("../model.gguf", folder.root) { header.inputStream() }
        assertNotEquals(first.id, second.id)
        assertNotEquals(first.localPath, second.localPath)
        assertEquals(folder.root, File(second.localPath!!).parentFile)
        assertTrue(repo.deleteModel(first.id))
        assertEquals("original", existing.readText())
        assertArrayEquals(header, File(second.localPath!!).readBytes())
    }

    @Test fun unreadableInvalidAndInterruptedImportsLeaveNoArtifacts() = runBlocking {
        val failed = runCatching { repo.importLocalModel("test.gguf", folder.root) { null } }
        assertTrue(failed.isFailure)
        val invalid = runCatching { repo.importLocalModel("test.gguf", folder.root) { "GGUF".byteInputStream() } }
        assertTrue(invalid.isFailure)
        val interrupted = runCatching {
            repo.importLocalModel("test.gguf", folder.root) {
                object : InputStream() {
                    private var remaining = 100
                    override fun read(): Int {
                        if (--remaining < 0) throw CancellationException("Copy cancelled")
                        return 1
                    }
                }
            }
        }
        assertTrue(interrupted.exceptionOrNull() is CancellationException)
        assertTrue(folder.root.listFiles()!!.isEmpty())
        assertTrue(dao.rows.isEmpty())
    }

    @Test fun failedDeletePreservesRowAndLegacySharedFileSurvivesUntilLastOwner() = runBlocking {
        val dir = folder.newFolder("not-empty")
        File(dir, "child").writeText("in use")
        val model = DownloadedModelEntity("one", "model", dir.absolutePath, 1L)
        dao.insertDownloadedModel(model)
        assertFalse(repo.deleteModel("one"))
        assertEquals(model, dao.rows["one"])
        val shared = folder.newFile("shared.gguf")
        dao.insertDownloadedModel(model.copy(localPath = shared.absolutePath))
        dao.insertDownloadedModel(model.copy(id = "two", localPath = shared.absolutePath))
        assertTrue(repo.deleteModel("one"))
        assertTrue(shared.exists())
        assertTrue(repo.deleteModel("two"))
        assertFalse(shared.exists())
    }

    private class Models : DownloadedModelDao {
        val rows = mutableMapOf<String, DownloadedModelEntity>()
        override fun getAllDownloadedModels() = flowOf(rows.values.toList())
        override suspend fun getDownloadedModelById(id: String) = rows[id]
        override suspend fun hasOtherOwner(path: String, id: String) =
            rows.values.any { it.localPath == path && it.id != id }
        override suspend fun insertDownloadedModel(model: DownloadedModelEntity) { rows[model.id] = model }
        override suspend fun deleteDownloadedModelById(id: String) { rows.remove(id) }
    }
}
