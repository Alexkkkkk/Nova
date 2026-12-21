package com.nova.app.agent

import kotlinx.coroutines.runBlocking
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
    fun rejectsPathsHiddenInsideOptions() = runBlocking {
        val executor = AgentExecutor(temporaryFolder.newFolder("workspace"))
        val result = runCatching { executor.run("grep --file=/etc/passwd pattern") }
        assertTrue(result.isFailure)
    }

}
