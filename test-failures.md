# Unit test failures

## 编译错误 / 失败断言
```
37:> Task :app:compileDebugKotlin FAILED
38:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsScreen.kt:103:21 Unresolved reference 'launch'.
39:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsScreen.kt:105:31 Suspend function 'suspend fun exportBackup(targetUri: Uri, includeCredentials: Boolean): String' should be called only from a coroutine or another suspend function.
40:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsScreen.kt:133:38 Unresolved reference 'FontWeight'.
41:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsScreen.kt:149:37 Unresolved reference 'launch'.
42:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsScreen.kt:151:47 Suspend function 'suspend fun importBackup(sourceUri: Uri, includeCredentials: Boolean): String' should be called only from a coroutine or another suspend function.
43:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:42 Cannot infer type for this parameter. Please specify it explicitly.
44:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:42 Not enough information to infer type argument for 'R'.
45:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:46 Cannot infer type for this parameter. Please specify it explicitly.
46:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:54 Cannot infer type for this parameter. Please specify it explicitly.
47:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:54 Not enough information to infer type argument for 'B'.
48:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:60 Unresolved reference 'displayName'.
257:BUILD FAILED in 1m 38s
```

## 错误原因链（Caused by 及 What went wrong）
```
38:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsScreen.kt:103:21 Unresolved reference 'launch'.
40:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsScreen.kt:133:38 Unresolved reference 'FontWeight'.
41:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsScreen.kt:149:37 Unresolved reference 'launch'.
43:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:42 Cannot infer type for this parameter. Please specify it explicitly.
45:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:46 Cannot infer type for this parameter. Please specify it explicitly.
46:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:54 Cannot infer type for this parameter. Please specify it explicitly.
48:e: file:///home/runner/work/litepan-android/litepan-android/app/src/main/java/top/literpan/app/ui/settings/SettingsViewModel.kt:178:60 Unresolved reference 'displayName'.
52:* What went wrong:
53:Execution failed for task ':app:compileDebugKotlin'.
63:org.gradle.api.tasks.TaskExecutionException: Execution failed for task ':app:compileDebugKotlin'.
95:Caused by: org.gradle.workers.internal.DefaultWorkerExecutor$WorkExecutionException: A failure occurred while executing org.jetbrains.kotlin.compilerRunner.GradleCompilerRunnerWithWorkers$GradleKotlinCompilerWorkAction
224:Caused by: org.jetbrains.kotlin.gradle.tasks.CompilationErrorException: Compilation error. See log for more details
```

## 最后 60 行
```
	at org.gradle.api.internal.tasks.execution.SkipTaskWithNoActionsExecuter.execute(SkipTaskWithNoActionsExecuter.java:57)
	at org.gradle.api.internal.tasks.execution.SkipOnlyIfTaskExecuter.execute(SkipOnlyIfTaskExecuter.java:74)
	at org.gradle.api.internal.tasks.execution.CatchExceptionTaskExecuter.execute(CatchExceptionTaskExecuter.java:36)
	at org.gradle.api.internal.tasks.execution.EventFiringTaskExecuter$1.executeTask(EventFiringTaskExecuter.java:77)
	at org.gradle.api.internal.tasks.execution.EventFiringTaskExecuter$1.call(EventFiringTaskExecuter.java:55)
	at org.gradle.api.internal.tasks.execution.EventFiringTaskExecuter$1.call(EventFiringTaskExecuter.java:52)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$CallableBuildOperationWorker.execute(DefaultBuildOperationRunner.java:209)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$CallableBuildOperationWorker.execute(DefaultBuildOperationRunner.java:204)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$2.execute(DefaultBuildOperationRunner.java:66)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$2.execute(DefaultBuildOperationRunner.java:59)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.execute(DefaultBuildOperationRunner.java:166)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.execute(DefaultBuildOperationRunner.java:59)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.call(DefaultBuildOperationRunner.java:53)
	at org.gradle.api.internal.tasks.execution.EventFiringTaskExecuter.execute(EventFiringTaskExecuter.java:52)
	at org.gradle.execution.plan.LocalTaskNodeExecutor.execute(LocalTaskNodeExecutor.java:42)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$InvokeNodeExecutorsAction.execute(DefaultTaskExecutionGraph.java:331)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$InvokeNodeExecutorsAction.execute(DefaultTaskExecutionGraph.java:318)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$BuildOperationAwareExecutionAction.lambda$execute$0(DefaultTaskExecutionGraph.java:314)
	at org.gradle.internal.operations.CurrentBuildOperationRef.with(CurrentBuildOperationRef.java:85)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$BuildOperationAwareExecutionAction.execute(DefaultTaskExecutionGraph.java:314)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$BuildOperationAwareExecutionAction.execute(DefaultTaskExecutionGraph.java:303)
	at org.gradle.execution.plan.DefaultPlanExecutor$ExecutorWorker.execute(DefaultPlanExecutor.java:459)
	at org.gradle.execution.plan.DefaultPlanExecutor$ExecutorWorker.run(DefaultPlanExecutor.java:376)
	at org.gradle.internal.concurrent.ExecutorPolicy$CatchAndRecordFailures.onExecute(ExecutorPolicy.java:64)
	at org.gradle.internal.concurrent.AbstractManagedExecutor$1.run(AbstractManagedExecutor.java:48)
Caused by: org.jetbrains.kotlin.gradle.tasks.CompilationErrorException: Compilation error. See log for more details
	at org.jetbrains.kotlin.gradle.tasks.TasksUtilsKt.throwExceptionIfCompilationFailed(tasksUtils.kt:21)
	at org.jetbrains.kotlin.compilerRunner.GradleKotlinCompilerWork.run(GradleKotlinCompilerWork.kt:119)
	at org.jetbrains.kotlin.compilerRunner.GradleCompilerRunnerWithWorkers$GradleKotlinCompilerWorkAction.execute(GradleCompilerRunnerWithWorkers.kt:76)
	at org.gradle.workers.internal.DefaultWorkerServer.execute(DefaultWorkerServer.java:63)
	at org.gradle.workers.internal.NoIsolationWorkerFactory$1$1.create(NoIsolationWorkerFactory.java:66)
	at org.gradle.workers.internal.NoIsolationWorkerFactory$1$1.create(NoIsolationWorkerFactory.java:62)
	at org.gradle.internal.classloader.ClassLoaderUtils.executeInClassloader(ClassLoaderUtils.java:100)
	at org.gradle.workers.internal.NoIsolationWorkerFactory$1.lambda$execute$0(NoIsolationWorkerFactory.java:62)
	at org.gradle.workers.internal.AbstractWorker$1.call(AbstractWorker.java:44)
	at org.gradle.workers.internal.AbstractWorker$1.call(AbstractWorker.java:41)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$CallableBuildOperationWorker.execute(DefaultBuildOperationRunner.java:209)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$CallableBuildOperationWorker.execute(DefaultBuildOperationRunner.java:204)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$2.execute(DefaultBuildOperationRunner.java:66)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$2.execute(DefaultBuildOperationRunner.java:59)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.execute(DefaultBuildOperationRunner.java:166)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.execute(DefaultBuildOperationRunner.java:59)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.call(DefaultBuildOperationRunner.java:53)
	at org.gradle.workers.internal.AbstractWorker.executeWrappedInBuildOperation(AbstractWorker.java:41)
	at org.gradle.workers.internal.NoIsolationWorkerFactory$1.execute(NoIsolationWorkerFactory.java:59)
	at org.gradle.workers.internal.DefaultWorkerExecutor.lambda$submitWork$0(DefaultWorkerExecutor.java:174)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner.runExecution(DefaultConditionalExecutionQueue.java:195)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner.access$700(DefaultConditionalExecutionQueue.java:128)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner$1.run(DefaultConditionalExecutionQueue.java:170)
	at org.gradle.internal.Factories$1.create(Factories.java:31)
	at org.gradle.internal.work.DefaultWorkerLeaseService.withLocks(DefaultWorkerLeaseService.java:267)
	at org.gradle.internal.work.DefaultWorkerLeaseService.runAsWorkerThread(DefaultWorkerLeaseService.java:131)
	at org.gradle.internal.work.DefaultWorkerLeaseService.runAsWorkerThread(DefaultWorkerLeaseService.java:136)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner.runBatch(DefaultConditionalExecutionQueue.java:165)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner.run(DefaultConditionalExecutionQueue.java:134)
	... 2 more


BUILD FAILED in 1m 38s
18 actionable tasks: 18 executed
```
