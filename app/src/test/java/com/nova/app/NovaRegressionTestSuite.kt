package com.nova.app

import com.nova.app.agent.AgentExecutorTest
import com.nova.app.ai.LlamaPromptTest
import com.nova.app.ai.AiLayerCoordinatorTest
import com.nova.app.ai.MemoryGuardTest
import com.nova.app.ai.MemoryLearningTest
import com.nova.app.ai.MemoryManagerDatabaseTest
import com.nova.app.ai.MemoryPressurePolicyTest
import com.nova.app.ai.ModelCatalogTest
import com.nova.app.ai.ModelFileIntegrityTest
import com.nova.app.ai.OptimizationTest
import com.nova.app.ai.PromptBudgetTest
import com.nova.app.ai.TokenEstimatorTest
import com.nova.app.update.AutoUpdaterTest
import com.nova.app.learning.SelfDevelopmentPolicyTest
import com.nova.app.network.WebSearchIntentTest
import org.junit.runner.RunWith
import org.junit.runners.Suite

/**
 * Единая точка запуска JVM regression tests Nova.
 *
 * Suite намеренно включает memory safety, optimization/profile synchronization,
 * model metadata, prompt/token accounting и update safety, чтобы CI мог запускать
 * один воспроизводимый набор без риска забыть новый regression class.
 */
@RunWith(Suite::class)
@Suite.SuiteClasses(
    AgentExecutorTest::class,
    LlamaPromptTest::class,
    AiLayerCoordinatorTest::class,
    MemoryGuardTest::class,
    MemoryLearningTest::class,
    MemoryManagerDatabaseTest::class,
    MemoryPressurePolicyTest::class,
    ModelCatalogTest::class,
    ModelFileIntegrityTest::class,
    OptimizationTest::class,
    PromptBudgetTest::class,
    TokenEstimatorTest::class,
    AutoUpdaterTest::class,
    SelfDevelopmentPolicyTest::class,
    WebSearchIntentTest::class
)
class NovaRegressionTestSuite
