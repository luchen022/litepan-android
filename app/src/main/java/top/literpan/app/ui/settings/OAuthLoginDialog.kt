package top.literpan.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import top.literpan.app.data.remote.OAuthClient
import top.literpan.app.data.remote.OAuthTokens

/**
 * 115 OAuth 授权对话框。
 *
 * 流程：start 拿授权 URL → Custom Tabs / 浏览器打开 → 后台轮询 status
 * → status=success 后等 2 秒 → 取 token → confirm-received。
 *
 * 注意：redirect_uri 固定在 oauth.litepan.top，浏览器不会自动跳回 App，
 * 所以必须在 App 内轮询检测，不要设计 deeplink 回调。
 */
@Composable
fun OAuthLoginDialog(
    oauthClient: OAuthClient,
    onSuccess: (OAuthTokens) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var statusText by remember { mutableStateOf("准备中…") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        scope.launch {
            try {
                val start = oauthClient.start()
                statusText = "正在打开授权页…"
                openUrl(context, start.oauthUrl)
                statusText = "请在浏览器中完成 115 授权"
                val tokens = oauthClient.awaitToken(start.sessionId) { s -> statusText = s }
                running = false
                onSuccess(tokens)
            } catch (e: Exception) {
                running = false
                errorText = e.message ?: "授权失败"
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("115 账号授权") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (running) CircularProgressIndicator()
                Text(statusText, style = MaterialTheme.typography.bodyMedium)
                errorText?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "授权完成后浏览器会停在 LitePan 授权页，这是正常的，App 会自动检测到结果。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            if (!running) {
                TextButton(onClick = onDismiss) { Text("关闭") }
            } else {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
