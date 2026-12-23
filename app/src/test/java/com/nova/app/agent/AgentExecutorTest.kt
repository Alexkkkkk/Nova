package com.nova.app.agent

import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Rule

class AgentExecutorTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun allowsSimpleReadOnlyWorkspaceCommand() = runBlocking {
        val root = temporaryFolder.newFolder("workspace")
        val result = AgentExecutor(root).run("pwd")
        assertTrue(result.exitCode == 0)
        assertTrue(result.output.contains(root.canonicalPath))
    }

    @Test
    fun rejectsShellOperatorsAndCommandChaining() = runBlocking {
        val executor = AgentExecutor(temporaryFolder.newFolder("workspace"))
        val result = runCatching { executor.run("pwd; whoami") }
        assertTrue(result.isFailure)
    }

    @Test
    fun rejectsCommandsOutsideAllowList() = runBlocking {
        val executor = AgentExecutor(temporaryFolder.newFolder("workspace"))
        val result = runCatching { executor.run("sh -c id") }
        assertTrue(result.isFailure)
    }

    @Test
    fun rejectsAbsolutePaths() = runBlocking {
        val executor = AgentExecutor(temporaryFolder.newFolder("workspace"))
        val result = runCatching { executor.run("cat /etc/passwd") }
        assertTrue(result.isFailure)
    }

    @Test
    fun rejectsPathTraversal() = runBlocking {
        val executor = AgentExecutor(temporaryFolder.newFolder("workspace"))
        val result = runCatching { executor.run("cat ../../private.txt") }
        assertTrue(result.isFailure)
    }
    @Test
    fun rejectsSymbolicLinksOutsideWorkspace() = runBlocking {
        val root = temporaryFolder.newFolder("workspace")
        val outside = temporaryFolder.newFile("outside-secret.txt").apply { writeText("secret") }
        Files.createSymbolicLink(File(root, "linked-secret.txt").toPath(), outside.toPath())

        val result = runCatching { AgentExecutor(root).run("cat linked-secret.txt") }
        assertTrue(result.isFailure)
    }

    @Test
    fun rejectsGrepOptionsThatReadExternalFilesOrFollowSymlinks() = runBlocking {
        val executor = AgentExecutor(temporaryFolder.newFolder("workspace"))
        val commands = listOf(
            "grep --file=patterns.txt secret",
            "grep -f patterns.txt secret",
            "grep --exclude-from=ignore.txt secret file.txt",
            "grep -R secret .",
            "grep -r secret ."
        )

        commands.forEach { command ->
            assertTrue("Expected sandbox to reject: $command", runCatching { executor.run(command) }.isFailure)
        }
    }

    @Test
    fun rejectsPathsHiddenInsideOptions() = runBlocking {
        val executor = AgentExecutor(temporaryFolder.newFolder("workspace"))
        val result = runCatching { executor.run("grep --file=/etc/passwd pattern") }
        assertTrue(result.isFailure)
    }

}
