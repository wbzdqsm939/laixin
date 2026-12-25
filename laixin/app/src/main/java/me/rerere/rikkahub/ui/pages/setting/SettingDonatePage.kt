/*
 * 来信 Inkwell · 衍生自橘瓣 OrangeChat、RikkaHub (https://github.com/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */
package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.theme.LocalStyleTokens
import android.content.ContentValues
import android.content.Context
import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.tide.TidePageTop

// 资源只存在于作者本机的发布源集。普通源码构建不展示入口，更不回退到上游赞助链接。
private const val ORIGINAL = "support/wechat.png"
private const val DETAIL = "support/wechat-code.png"
internal fun hasWeChatCard(assets: AssetManager): Boolean = try {
    assets.open(ORIGINAL).use { it.read() >= 0 }
} catch (_: java.io.IOException) { false }

private data class CardImages(val original: ImageBitmap?, val detail: ImageBitmap?)

private fun AssetManager.readCard(name: String): ImageBitmap? = try {
    open(name).use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
} catch (_: java.io.IOException) { null }

@Composable
fun SettingDonatePage() {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val title = stringResource(R.string.setting_page_donate)
    val images by produceState<CardImages?>(null, app) {
        value = withContext(Dispatchers.IO) { CardImages(app.assets.readCard(ORIGINAL), app.assets.readCard(DETAIL)) }
    }
    var zoom by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var usePicker by rememberSaveable { mutableStateOf(Build.VERSION.SDK_INT < 29) }
    BackHandler(zoom) { zoom = false }
    fun notify(result: Int) = Toast.makeText(app, result, Toast.LENGTH_SHORT).show()
    fun save(to: Uri?) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (to != null) app.copyOriginal(to)
                    else if (Build.VERSION.SDK_INT >= 29) app.saveOriginalToPhotos()
                    else error("请使用系统文件选择器")
                }
                notify(R.string.donate_saved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                usePicker = true
                notify(R.string.donate_save_failed)
            } finally {
                saving = false
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) save(uri)
    }
    Scaffold(
        containerColor = colors.background,
        topBar = {
            if (LocalStyleTokens.current.framework.settings == me.rerere.rikkahub.ui.theme.SettingsLayout.ROWS) TidePageTop(title)
            else TopAppBar(title = { Text(title) }, navigationIcon = { BackButton() })
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            val data = images
            val original = data?.original
            if (data == null) CircularProgressIndicator()
            else if (original == null) Text(stringResource(R.string.donate_page_unavailable))
            else {
                val detail = data.detail
                val enlarged = zoom && detail != null
                val action = stringResource(if (enlarged) R.string.donate_code_original else R.string.donate_code_enlarge)
                val width = Modifier.widthIn(max = 420.dp).fillMaxWidth()
                Image(
                    bitmap = if (enlarged) checkNotNull(detail) else original,
                    contentDescription = stringResource(R.string.donate_code_description),
                    modifier = width.aspectRatio(1f).clip(RoundedCornerShape(18.dp))
                        .clickable(enabled = detail != null, onClickLabel = action, role = Role.Button) { zoom = !zoom }
                        .then(if (enlarged) Modifier.background(Color.White).padding(16.dp) else Modifier),
                    contentScale = ContentScale.Fit,
                )
                if (detail != null) TextButton(onClick = { zoom = !zoom }) { Text(action) }
                Text(stringResource(R.string.donate_optional), color = colors.onSurface,
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Button(
                    onClick = {
                        if (!usePicker) save(null)
                        else try { picker.launch("Inkwell-WeChat.png") }
                        catch (_: Exception) { notify(R.string.donate_save_failed) }
                    },
                    enabled = !saving,
                    modifier = width.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(stringResource(if (usePicker) R.string.donate_save_file else R.string.donate_save_album))
                }
                Text(stringResource(R.string.donate_scan_instructions), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        }
    }
}

// 保存原始 PNG 字节，不截屏、不重编码，亦不申请读取用户相册的权限。
private fun Context.copyOriginal(uri: Uri) {
    assets.open(ORIGINAL).use { input ->
        checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { output -> check(input.copyTo(output) > 0L) }
    }
}

@RequiresApi(29)
private fun Context.saveOriginalToPhotos() {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Inkwell-WeChat-${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Inkwell")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val row = checkNotNull(contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    try {
        copyOriginal(row)
        val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        check(contentResolver.update(row, ready, null, null) == 1)
    } catch (error: Exception) {
        runCatching { contentResolver.delete(row, null, null) }
        throw error
    }
}
