package me.andrew.assistant

import android.annotation.SuppressLint
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** 페이지 글을 모델에 넘길 만큼만: 빈 줄과 되풀이되는 줄(메뉴)을 빼고 앞에서부터 [max]자. 2,500자면 첫 글자까지 14~18초, 1,500자면 9~12초였고 맞힌 수는 같았다 (2026-12-29). */
// ponytail: 앞부분만 본다. 답이 긴 글의 뒤에 있으면 못 찾는다. 필요해지면 질문의 낱말이 있는 문단을 고른다.
fun pageText(raw: String, max: Int = 1_500): String =
    raw.lines().map { it.replace(Regex("[\\s\\u200b]+"), " ").trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n").take(max)

/** 지금 페이지의 글. 기사처럼 본문이 하나로 표시된 페이지는 메뉴를 빼고 본문만 읽는다. */
private const val BODY = """(function() {
  var a = document.querySelectorAll('article'), m = a.length == 1 ? a[0] : document.querySelector('main, [role=main]');
  var t = m ? m.innerText : '';
  return (t.length > 300 ? t : document.body ? document.body.innerText : '').slice(0, 40000);
})()"""

/**
 * 앱 안의 웹 화면. 사용자가 연 페이지를 그대로 보여 주고, 아래 버튼([label])을 누를 때만 지금 페이지의 글을 [read]로 넘긴다. [busy]면 앞의 답을 기다리는 중이다.
 * 앱이나 모델이 페이지를 누르거나 뒤에서 열지 않는다. https만 연다 (다른 앱을 여는 링크도 막는다).
 */
@SuppressLint("SetJavaScriptEnabled") // 네이버가 스크립트로 그린다. 페이지에 앱의 기능을 열어 주지 않는다 (addJavascriptInterface 없음)
@Composable
fun Web(url: String, label: String, busy: Boolean, modifier: Modifier, onBack: () -> Unit, read: (String) -> Unit) {
    var host by remember { mutableStateOf("") }
    var web by remember { mutableStateOf<WebView?>(null) }
    var empty by remember { mutableStateOf(false) }
    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: onBack() }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ 대화로", color = Mint) }
            Text(host, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(0.dp)),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme != "https"
                        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) { host = android.net.Uri.parse(url).host.orEmpty(); empty = false }
                        // 페이지가 메모리를 다 써 죽어도 앱은 죽지 않게
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { onBack(); return true }
                    }
                    loadUrl(url)
                    web = this
                }
            },
            onRelease = { it.destroy() },
        )
        Text(
            if (empty) "이 페이지에서는 글을 읽지 못했어요" else if (busy) "앞의 답을 쓰는 중이에요" else label,
            Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(50)).background(if (empty || busy) MaterialTheme.colorScheme.outline else Mint)
                .press {
                    if (!busy) web?.evaluateJavascript(BODY) { json ->
                        val text = runCatching { org.json.JSONTokener(json).nextValue() as? String }.getOrNull().orEmpty()
                        if (pageText(text).length < 80) empty = true else read(text)
                    }
                }.padding(vertical = 14.dp),
            color = Color.White, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        )
    }
}
