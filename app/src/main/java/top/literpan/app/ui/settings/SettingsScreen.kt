package top.literpan.app.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.Checkbox
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import top.literpan.app.BuildConfig
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import top.literpan.app.AppContainer
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.data.local.LibraryEntity
import top.literpan.app.data.settings.PlayerMode
import top.literpan.app.data.settings.ThemeMode
import top.literpan.app.ui.common.DangerousConfirmDialog
import top.literpan.app.ui.common.formatBytes
import androidx.compose.material3.Button

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    vm: SettingsViewModel = viewModel(
        viewModelStoreOwner = LocalContext.current as androidx.activity.ComponentActivity,
    ) { SettingsViewModel(container) },
) {
    val accounts by vm.accountList.collectAsStateWithLifecycle()
    val libraries by vm.libraryList.collectAsStateWithLifecycle()
    val theme by vm.themeMode.collectAsStateWithLifecycle()
    val player by vm.playerMode.collectAsStateWithLifecycle()
    val ua by vm.userAgent.collectAsStateWithLifecycle()
    val intervalMs by vm.requestIntervalMs.collectAsStateWithLifecycle()
    var showInterval by remember { mutableStateOf(false) }
    var showCrash by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    // 用可重读的状态：清除后要立刻变回「没有记录」，
    // 之前用 remember 只读一次，清完界面上还是旧内容。
    var crashLog by remember { mutableStateOf(top.literpan.app.data.CrashLogger.read(ctx)) }
    var diagnoseLog by remember {
        mutableStateOf(top.literpan.app.data.CrashLogger.readDiagnose(ctx))
    }
    var showDiagnose by remember { mutableStateOf(false) }
    val stats by vm.perAccountStats.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    // ---- 备份/恢复
    var backupBusy by remember { mutableStateOf(false) }
    var backupResult by remember { mutableStateOf<String?>(null) }
    // 三个独立状态，不要混用：
    // showExportConfirm = 导出确认弹窗是否显示
    // exportIncludesCreds = 本次导出是否带凭证（决定实际导出行为）
    var showExportConfirm by remember { mutableStateOf(false) }
    var exportIncludesCreds by remember { mutableStateOf(false) }
    var pendingImportUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingImportWithCreds by remember { mutableStateOf(false) }
    val backupScope = rememberCoroutineScope()

    // 导出：选保存位置
    val exportLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument(
            "application/zip",
        )
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        backupScope.launch {
            backupBusy = true
            backupResult = vm.exportBackup(
                targetUri = uri,
                includeCredentials = exportIncludesCreds,
            )
            backupBusy = false
        }
    }

    // 导入：选文件
    val importLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pendingImportUri = uri
        pendingImportWithCreds = false
    }

    // 导入确认：覆盖是不可逆的，必须让用户明确同意
    pendingImportUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImportUri = null },
            title = { Text("确认恢复？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("这会**覆盖**当前的媒体库、图片和 NFO 文件，无法撤销。")
                    Text(
                        "账号 token：",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = pendingImportWithCreds,
                            onCheckedChange = { pendingImportWithCreds = it },
                        )
                        Text("同时恢复账号登录凭证", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = uri
                        pendingImportUri = null
                        backupScope.launch {
                            backupBusy = true
                            backupResult = vm.importBackup(target, pendingImportWithCreds)
                            backupBusy = false
                        }
                    },
                ) { Text("覆盖并恢复") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportUri = null }) { Text("取消") }
            },
        )
    }

    // 导出确认：包含 token 必须提示风险，给用户一个「不带凭证」的选择
    if (showExportConfirm) {
        AlertDialog(
            onDismissRequest = { showExportConfirm = false },
            title = { Text("导出配置与数据") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("选择导出内容：")
                    Text(
                        "· 含凭证：导出包里带 115 账号的 access token，" +
                            "换设备后不用重新授权。\n" +
                            "· 不含凭证：只导媒体库、图片和 NFO，" +
                            "新设备上重新登录即可。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "含凭证的导出包一旦泄露，别人可以用你的身份访问网盘。" +
                            "请勿分享给他人。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExportConfirm = false
                        exportIncludesCreds = true
                        exportLauncher.launch(
                            "literpan-backup-${System.currentTimeMillis()}.zip"
                        )
                    },
                ) { Text("含凭证导出") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showExportConfirm = false }) { Text("取消") }
                    TextButton(
                        onClick = {
                            showExportConfirm = false
                            exportIncludesCreds = false
                            exportLauncher.launch(
                                "literpan-backup-${System.currentTimeMillis()}.zip"
                            )
                        },
                    ) { Text("不含凭证") }
                }
            },
        )
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }

    var showTheme by remember { mutableStateOf(false) }
    var showPlayer by remember { mutableStateOf(false) }
    var showUa by remember { mutableStateOf(false) }
    var deleteAccount by remember { mutableStateOf<AccountEntity?>(null) }
    var clearDataAccount by remember { mutableStateOf<AccountEntity?>(null) }
    var deleteLibrary by remember { mutableStateOf<LibraryEntity?>(null) }
    var showOAuth by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(title = { Text("设置") })
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                // 账号
                SectionHeader("账号")
                accounts.forEach { acc ->
                    AccountRow(
                        account = acc,
                        stats = stats[acc.id],
                        onClick = {
                            if (acc.isDefault) return@AccountRow
                            vm.setDefaultAccount(acc.id)
                        },
                        onDelete = { deleteAccount = acc },
                        onClearData = { clearDataAccount = acc },
                    )
                }
                if (accounts.isEmpty()) {
                    ItemRow(title = "尚未添加账号", subtitle = "点下方按钮完成 115 授权")
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Button(onClick = { showOAuth = true }) { Text("添加 115 账号") }
                }

                HorizontalDivider()

                // 影视库管理
                SectionHeader("影视库")
                libraries.forEach { lib ->
                    ItemRow(
                        title = lib.name,
                        subtitle = "账号：${accounts.firstOrNull { it.id == lib.accountId }?.name ?: "未知"}",
                        onClick = { deleteLibrary = lib },
                    )
                }
                if (libraries.isEmpty()) ItemRow(title = "还没有影视库", subtitle = "在影视库页新建")

                HorizontalDivider()

                // 目录数据
                SectionHeader("网络")
                ItemRow(
                    title = "请求间隔",
                    subtitle = if (intervalMs <= 0L) {
                        "不限速（容易被 115 限流）"
                    } else {
                        "每次请求间隔 ${intervalMs}ms"
                    },
                    onClick = { showInterval = true },
                )

                HorizontalDivider()

                SectionHeader("目录数据")
                val totalDirs = stats.values.sumOf { it.dirCount }
                val totalItems = stats.values.sumOf { it.itemCount }
                ItemRow(
                    title = "$totalDirs 个目录 · $totalItems 个条目",
                    subtitle = "目录数据是持久化数据，不会被「清除缓存」影响",
                )

                HorizontalDivider()

                // 播放
                SectionHeader("播放")
                ItemRow(
                    title = "播放器",
                    subtitle = if (player == PlayerMode.INTERNAL) "内置播放器" else "外部播放器",
                    onClick = { showPlayer = true },
                )
                ItemRow(
                    title = "播放器 UA",
                    subtitle = ua.take(48) + if (ua.length > 48) "…" else "",
                    onClick = { showUa = true },
                )

                HorizontalDivider()

                // 外观
                SectionHeader("外观")
                ItemRow(
                    title = "主题模式",
                    subtitle = when (theme) {
                        ThemeMode.SYSTEM -> "跟随系统"
                        ThemeMode.LIGHT -> "浅色"
                        ThemeMode.DARK -> "深色"
                    },
                    onClick = { showTheme = true },
                )

                HorizontalDivider()

                // 备份与恢复
                SectionHeader("备份与恢复")
                Text(
                    "导出账号、媒体库、图片和 NFO 到本地 zip。整个过程不访问云端。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
                ItemRow(
                    title = "导出配置与数据",
                    subtitle = if (backupBusy) "处理中…" else "选择保存位置",
                    onClick = {
                        if (backupBusy) return@ItemRow
                        showExportConfirm = true
                    },
                )
                ItemRow(
                    title = "从备份恢复",
                    subtitle = if (backupBusy) "处理中…" else "选择备份文件（会覆盖现有数据）",
                    onClick = {
                        if (backupBusy) return@ItemRow
                        importLauncher.launch(arrayOf("application/zip", "*/*"))
                    },
                )

                HorizontalDivider()

                // 关于
                SectionHeader("关于")
                ItemRow(
                    title = "版本信息",
                    subtitle = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                )
                ItemRow(
                    title = "崩溃日志",
                    subtitle = if (crashLog.isNullOrBlank()) "没有记录" else "有记录，点击查看",
                    onClick = {
                        if (!crashLog.isNullOrBlank()) showCrash = true
                    },
                )
                ItemRow(
                    title = "诊断日志",
                    subtitle = if (diagnoseLog.isNullOrBlank()) {
                        "没有记录（上传等失败的详细信息会记在这里）"
                    } else {
                        "有记录，点击查看"
                    },
                    onClick = {
                        diagnoseLog = top.literpan.app.data.CrashLogger.readDiagnose(ctx)
                        if (!diagnoseLog.isNullOrBlank()) showDiagnose = true
                    },
                )
                ItemRow(
                    title = "开源许可",
                    subtitle = "基于 LitePan，PolyForm Noncommercial 1.0.0，禁止商用",
                )
            }
        }
        SnackbarHost(hostState = snackbar, modifier = Modifier.align(Alignment.BottomCenter))
    }

    if (showCrash && !crashLog.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = { showCrash = false },
            title = { Text("崩溃日志") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    SelectionContainer {
                        Text(
                            crashLog!!,
                            fontSize = 11.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCrash = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        top.literpan.app.data.CrashLogger.clear(ctx)
                        crashLog = null
                        showCrash = false
                    },
                ) { Text("清除") }
            },
        )
    }

    if (showDiagnose && !diagnoseLog.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = { showDiagnose = false },
            title = { Text("诊断日志") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    SelectionContainer {
                        Text(
                            diagnoseLog!!,
                            fontSize = 10.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDiagnose = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        top.literpan.app.data.CrashLogger.clearDiagnose(ctx)
                        diagnoseLog = null
                        showDiagnose = false
                    },
                ) { Text("清除") }
            },
        )
    }

    // 备份结果提示
    backupResult?.let { msg ->
        val ok = msg.startsWith("已导出") || msg.startsWith("已恢复")
        val needsRestart = msg.contains("重新打开")
        AlertDialog(
            onDismissRequest = { backupResult = null },
            title = { Text(if (ok) "完成" else "失败") },
            text = { Text(msg, fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = { backupResult = null }) {
                    Text(if (needsRestart) "知道了，我去重启" else "好")
                }
            },
        )
    }

    if (showInterval) {
        RequestIntervalDialog(
            current = intervalMs,
            onDismiss = { showInterval = false },
            onConfirm = { ms ->
                vm.setRequestInterval(ms)
                showInterval = false
            },
        )
    }

    if (showOAuth) {
        OAuthLoginDialog(
            oauthClient = container.oauthClient,
            onSuccess = { tokens ->
                vm.onOAuthSuccess(tokens.accessToken, tokens.refreshToken, "115 账号")
                showOAuth = false
            },
            onDismiss = { showOAuth = false },
        )
    }

    if (showTheme) {
        ChoiceDialog(
            title = "主题模式",
            options = listOf(
                ThemeMode.SYSTEM to "跟随系统",
                ThemeMode.LIGHT to "浅色",
                ThemeMode.DARK to "深色",
            ),
            selected = theme,
            onSelect = { vm.setTheme(it); showTheme = false },
            onDismiss = { showTheme = false },
        )
    }

    if (showPlayer) {
        ChoiceDialog(
            title = "播放器",
            options = listOf(
                PlayerMode.INTERNAL to "内置播放器",
                PlayerMode.EXTERNAL to "外部播放器",
            ),
            selected = player,
            onSelect = { vm.setPlayerMode(it); showPlayer = false },
            onDismiss = { showPlayer = false },
        )
    }

    if (showUa) {
        AlertDialog(
            onDismissRequest = { showUa = false },
            title = { Text("播放器 UA") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ua, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "UA 必须与取直链时一致，随意修改会导致 115 拒绝播放。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.resetUserAgent(); showUa = false }) { Text("恢复默认") }
            },
            dismissButton = { TextButton(onClick = { showUa = false }) { Text("关闭") } },
        )
    }

    // 危险操作：5 秒倒计时确认
    deleteAccount?.let { acc ->
        val st = stats[acc.id]
        val boundLibraries = libraries.count { it.accountId == acc.id }
        DangerousConfirmDialog(
            title = "删除账号「${acc.name}」？",
            impacts = listOf(
                "访问凭证与刷新令牌",
                "已拉取的 ${st?.dirCount ?: 0} 个目录 / ${st?.itemCount ?: 0} 个条目",
                "绑定该账号的 $boundLibraries 个影视库及其条目",
                "对应的本地 NFO 与海报文件",
            ),
            confirmText = "确认删除",
            onConfirm = { vm.deleteAccount(acc.id); deleteAccount = null },
            onDismiss = { deleteAccount = null },
        )
    }

    clearDataAccount?.let { acc ->
        val st = stats[acc.id]
        DangerousConfirmDialog(
            title = "清空「${acc.name}」的目录数据？",
            impacts = listOf(
                "${st?.dirCount ?: 0} 个目录、${st?.itemCount ?: 0} 个条目将从本地删除",
                "再次进入这些目录需要联网重新拉取",
                "影视库条目与 NFO/海报不受影响",
            ),
            confirmText = "确认清空",
            onConfirm = { vm.clearDirData(acc.id); clearDataAccount = null },
            onDismiss = { clearDataAccount = null },
        )
    }

    deleteLibrary?.let { lib ->
        DangerousConfirmDialog(
            title = "删除影视库「${lib.name}」？",
            impacts = listOf(
                "库内全部条目记录",
                "本地 NFO 与海报文件",
                "网盘上的原视频不受影响",
            ),
            confirmText = "确认删除",
            onConfirm = { vm.deleteLibrary(lib.id); deleteLibrary = null },
            onDismiss = { deleteLibrary = null },
        )
    }
}

/** 请求间隔选择。间隔越小越快，但更容易被 115 风控限流。 */
@Composable
private fun RequestIntervalDialog(
    current: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    val options = listOf(
        400L to "400ms · 较快（可能触发限流）",
        800L to "800ms · 默认，稳定",
        1500L to "1500ms · 保守",
        2500L to "2500ms · 很慢但最安全",
        0L to "不限速（不推荐）",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("请求间隔") },
        text = {
            Column {
                Text(
                    "扫描大目录会发很多请求。间隔太小容易被 115 限流，反而更慢。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(8.dp))
                options.forEach { (ms, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onConfirm(ms) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = current == ms,
                            onClick = { onConfirm(ms) },
                        )
                        Text(label, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun ItemRow(title: String, subtitle: String? = null, onClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onClick != null) {
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AccountRow(
    account: AccountEntity,
    stats: top.literpan.app.data.DirStats?,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onClearData: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(account.name, style = MaterialTheme.typography.bodyLarge)
                    if (account.isDefault) {
                        Text(
                            "  默认",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                val vip = account.vipName
                val usage = if (account.totalBytes > 0) {
                    "${formatBytes(account.usedBytes)} / ${formatBytes(account.totalBytes)}"
                } else {
                    "容量未获取"
                }
                Text(
                    listOfNotNull(vip, usage).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onClick) { Text("设为默认") }
                TextButton(onClick = onClearData) { Text("清空目录数据") }
                TextButton(onClick = onDelete) { Text("删除账号") }
            }
            Text(
                "已拉取 ${stats?.dirCount ?: 0} 个目录 / ${stats?.itemCount ?: 0} 个条目",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(value) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == selected, onClick = { onSelect(value) })
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
