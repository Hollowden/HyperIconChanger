package com.hypericon.changer

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/** 列表项应用模型 */
data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val isCustomized: Boolean,
    val iconBitmap: Bitmap,
)

/** 列表筛选模式 */
private enum class FilterTab(val label: String) {
    USER("用户应用"),
    CUSTOMIZED("已自定义"),
    ALL("全部应用"),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        val store = IconStore(applicationContext)
        val engine = ThemeIconEngine(applicationContext, store)

        setContent {
            val isDark = isSystemInDarkTheme()
            MiuixTheme(colors = if (isDark) darkColorScheme() else lightColorScheme()) {
                CompositionLocalProvider(LocalContentColor provides MiuixTheme.colorScheme.onBackground) {
                    HyperIconApp(store = store, engine = engine)
                }
            }
        }
    }
}

@Composable
private fun HyperIconApp(
    store: IconStore,
    engine: ThemeIconEngine,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MiuixTheme.colorScheme

    var allApps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }
    var isLoadingApps by remember { mutableStateOf(true) }
    var isBusy by remember { mutableStateOf(false) }
    var busyText by remember { mutableStateOf("") }
    var rootReady by remember { mutableStateOf<Boolean?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var activeTab by remember { mutableStateOf(FilterTab.USER) }
    var selectedApp by remember { mutableStateOf<InstalledAppItem?>(null) }
    var restartLauncherOnApply by remember { mutableStateOf(true) }

    fun reloadApps() {
        scope.launch {
            isLoadingApps = true
            val list = withContext(Dispatchers.IO) {
                loadInstalledApps(context, store)
            }
            allApps = list
            isLoadingApps = false
        }
    }

    LaunchedEffect(Unit) {
        launch(Dispatchers.IO) {
            rootReady = engine.checkRootAvailable()
        }
        reloadApps()
    }

    val customizedCount = remember(allApps) { allApps.count { it.isCustomized } }
    val filteredApps = remember(allApps, searchQuery, activeTab) {
        val q = searchQuery.trim().lowercase()
        allApps.filter { app ->
            val tabMatch = when (activeTab) {
                FilterTab.USER -> !app.isSystem || app.isCustomized
                FilterTab.CUSTOMIZED -> app.isCustomized
                FilterTab.ALL -> true
            }
            val queryMatch = q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            tabMatch && queryMatch
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        AnimatedContent(
            targetState = selectedApp,
            label = "main_nav",
        ) { editing ->
            if (editing == null) {
                AppListScreen(
                    apps = filteredApps,
                    customizedCount = customizedCount,
                    isLoading = isLoadingApps,
                    rootReady = rootReady,
                    onRecheckRoot = {
                        scope.launch {
                            rootReady = null
                            val ok = withContext(Dispatchers.IO) { engine.checkRootAvailable() }
                            rootReady = ok
                            Toast.makeText(
                                context,
                                if (ok) "Root 权限已就绪" else "未检测到 Root，请在 KernelSU / Magisk 中为「图标工坊」开启 Root 授权",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    activeTab = activeTab,
                    onTabChange = { activeTab = it },
                    onSelectApp = { selectedApp = it },
                    onQuickRestore = { app ->
                        scope.launch {
                            isBusy = true
                            busyText = "正在还原 ${app.label}..."
                            val res = withContext(Dispatchers.IO) {
                                engine.restoreSingleIcon(app.packageName, restartLauncher = restartLauncherOnApply)
                            }
                            isBusy = false
                            Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                            if (res.ok) reloadApps()
                        }
                    },
                    onReapplyAll = {
                        scope.launch {
                            isBusy = true
                            busyText = "正在重新应用全部自定义图标..."
                            val res = withContext(Dispatchers.IO) {
                                engine.reapplyAllCustomIcons(restartLauncher = true)
                            }
                            isBusy = false
                            Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRefreshLauncher = {
                        scope.launch {
                            isBusy = true
                            busyText = "正在刷新桌面..."
                            val res = withContext(Dispatchers.IO) { engine.restartHomeLauncher() }
                            isBusy = false
                            Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRestoreAll = {
                        scope.launch {
                            isBusy = true
                            busyText = "正在还原全部自定义图标..."
                            val res = withContext(Dispatchers.IO) {
                                engine.restoreAllCustomIcons(restartLauncher = true)
                            }
                            isBusy = false
                            Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                            if (res.ok) reloadApps()
                        }
                    },
                )
            } else {
                IconEditorScreen(
                    app = editing,
                    store = store,
                    restartLauncher = restartLauncherOnApply,
                    onRestartLauncherChange = { restartLauncherOnApply = it },
                    onBack = { selectedApp = null },
                    onApply = { pngBytes ->
                        scope.launch {
                            isBusy = true
                            busyText = "正在应用 ${editing.label} 图标..."
                            val res = withContext(Dispatchers.IO) {
                                engine.applySingleIcon(
                                    pkg = editing.packageName,
                                    appLabel = editing.label,
                                    pngBytes = pngBytes,
                                    restartLauncher = restartLauncherOnApply,
                                )
                            }
                            isBusy = false
                            Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                            if (res.ok) {
                                selectedApp = null
                                reloadApps()
                            }
                        }
                    },
                    onRestore = {
                        scope.launch {
                            isBusy = true
                            busyText = "正在还原 ${editing.label} 图标..."
                            val res = withContext(Dispatchers.IO) {
                                engine.restoreSingleIcon(editing.packageName, restartLauncher = restartLauncherOnApply)
                            }
                            isBusy = false
                            Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                            if (res.ok) {
                                selectedApp = null
                                reloadApps()
                            }
                        }
                    },
                )
            }
        }

        // 执行中的半透明阻塞遮罩
        if (isBusy) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center,
            ) {
                Card(
                    modifier = Modifier.padding(horizontal = 32.dp),
                    cornerRadius = 18.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = busyText.ifEmpty { "处理中..." },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "原子写入主题图标包，不影响原 APK 与耗电",
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppListScreen(
    apps: List<InstalledAppItem>,
    customizedCount: Int,
    isLoading: Boolean,
    rootReady: Boolean?,
    onRecheckRoot: () -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    activeTab: FilterTab,
    onTabChange: (FilterTab) -> Unit,
    onSelectApp: (InstalledAppItem) -> Unit,
    onQuickRestore: (InstalledAppItem) -> Unit,
    onReapplyAll: () -> Unit,
    onRefreshLauncher: () -> Unit,
    onRestoreAll: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部大标题 + 零耗电状态提示
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "图标工坊",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBackground,
                    )
                    Text(
                        text = "HyperOS 零耗电图标替换 · 不改原 APK",
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                }
                val badgeBg = when (rootReady) {
                    true -> Color(0xFF1F9D55).copy(alpha = 0.14f)
                    false -> Color(0xFFE53935).copy(alpha = 0.14f)
                    null -> colors.surfaceVariant
                }
                val badgeFg = when (rootReady) {
                    true -> Color(0xFF1F9D55)
                    false -> Color(0xFFE53935)
                    null -> colors.onSurfaceVariantSummary
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(badgeBg)
                        .clickable(onClick = onRecheckRoot)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = when (rootReady) {
                            true -> "Root 已就绪"
                            false -> "点此检测 Root"
                            null -> "检测中"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = badgeFg,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // 顶部快捷操作栏（换主题重应用 / 刷新桌面 / 全部还原）
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    ActionPill(
                        text = "刷新桌面",
                        highlight = false,
                        onClick = onRefreshLauncher,
                    )
                }
                if (customizedCount > 0) {
                    item {
                        ActionPill(
                            text = "换主题后重应用 ($customizedCount)",
                            highlight = true,
                            onClick = onReapplyAll,
                        )
                    }
                    item {
                        ActionPill(
                            text = "还原全部",
                            highlight = false,
                            onClick = onRestoreAll,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 搜索框
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                if (searchQuery.isEmpty()) {
                    Text(
                        text = "搜索应用名称或包名...",
                        fontSize = 14.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = colors.onSurface,
                            fontSize = 14.sp,
                        ),
                        cursorBrush = SolidColor(colors.primary),
                        modifier = Modifier.weight(1f),
                    )
                    if (searchQuery.isNotEmpty()) {
                        Text(
                            text = "清除",
                            fontSize = 12.sp,
                            color = colors.primary,
                            modifier = Modifier
                                .clickable { onSearchChange("") }
                                .padding(start = 8.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 分类筛选 Tab
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    val label = if (tab == FilterTab.CUSTOMIZED && customizedCount > 0) {
                        "${tab.label} ($customizedCount)"
                    } else {
                        tab.label
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) colors.primary else colors.surface)
                            .clickable { onTabChange(tab) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = label,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) colors.onPrimary else colors.onSurface,
                        )
                    }
                }
            }
        }

        // 应用列表
        if (isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在加载应用列表...", color = colors.onSurfaceVariantSummary)
            }
        } else if (apps.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (activeTab == FilterTab.CUSTOMIZED) "还没有自定义任何图标，点任意应用开始吧" else "没有匹配的应用",
                    color = colors.onSurfaceVariantSummary,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(apps, key = { it.packageName }) { app ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectApp(app) },
                        cornerRadius = 16.dp,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Image(
                                bitmap = app.iconBitmap.asImageBitmap(),
                                contentDescription = app.label,
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(11.dp)),
                                contentScale = ContentScale.Crop,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = app.label,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (app.isCustomized) {
                                        Spacer(Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(colors.primary.copy(alpha = 0.14f))
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                text = "已改",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.primary,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = app.packageName,
                                    fontSize = 11.sp,
                                    color = colors.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (app.isCustomized) {
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.surfaceVariant)
                                        .clickable { onQuickRestore(app) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text("还原", fontSize = 12.sp, color = colors.onSurface)
                                }
                            } else {
                                Text(
                                    text = "替换 ›",
                                    fontSize = 13.sp,
                                    color = colors.primary,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IconEditorScreen(
    app: InstalledAppItem,
    store: IconStore,
    restartLauncher: Boolean,
    onRestartLauncherChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onApply: (ByteArray) -> Unit,
    onRestore: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MiuixTheme.colorScheme

    var sourceBitmap by remember(app.packageName) {
        mutableStateOf(store.loadCustomBitmap(app.packageName))
    }
    var scale by remember(app.packageName) { mutableFloatStateOf(1.0f) }
    var offsetX by remember(app.packageName) { mutableFloatStateOf(0.0f) }
    var offsetY by remember(app.packageName) { mutableFloatStateOf(0.0f) }
    var shapeMode by remember(app.packageName) { mutableStateOf(IconShapeMode.HYPER_SQUIRCLE) }
    var bgMode by remember(app.packageName) { mutableStateOf(IconBgMode.TRANSPARENT) }

    val editConfig = remember(scale, offsetX, offsetY, shapeMode, bgMode) {
        IconEditConfig(
            scale = scale,
            offsetX = offsetX,
            offsetY = offsetY,
            shape = shapeMode,
            bgMode = bgMode,
        )
    }

    val previewBitmap = remember(sourceBitmap, editConfig) {
        sourceBitmap?.let { IconRenderer.renderIcon(it, editConfig, size = 256) }
    }

    val pickImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) { IconRenderer.decodeUri(context, uri) }
                if (bmp != null) {
                    sourceBitmap = bmp
                    scale = 1.0f
                    offsetX = 0.0f
                    offsetY = 0.0f
                } else {
                    Toast.makeText(context, "图片读取失败，请换一张图", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        // 顶栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surface)
                    .clickable(onClick = onBack)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text("‹ 返回", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = app.packageName,
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // 原图标 vs 新图标实时预览卡片
        Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(
                            bitmap = app.iconBitmap.asImageBitmap(),
                            contentDescription = "当前图标",
                            modifier = Modifier
                                .size(68.dp)
                                .clip(RoundedCornerShape(16.dp)),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("当前图标", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                    }

                    Text("→", fontSize = 22.sp, color = colors.onSurfaceVariantSummary)

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(colors.surfaceVariant.copy(alpha = 0.6f))
                                .border(1.dp, colors.outline.copy(alpha = 0.35f), RoundedCornerShape(22.dp))
                                .clickable { pickImageLauncher.launch("image/*") },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (previewBitmap != null) {
                                Image(
                                    bitmap = previewBitmap.asImageBitmap(),
                                    contentDescription = "预览图标",
                                    modifier = Modifier.size(84.dp),
                                )
                            } else {
                                Text(
                                    text = "+ 选图",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.primary,
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("新图标预览 (256px)", fontSize = 12.sp, color = colors.primary)
                    }
                }

                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = { pickImageLauncher.launch("image/*") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(
                        text = if (sourceBitmap == null) "从相册选择图片" else "重新从相册选图",
                        color = colors.onPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // 形状与背景选择
        Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("图标形状", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(IconShapeMode.entries) { m ->
                        val sel = m == shapeMode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) colors.primary else colors.surfaceVariant)
                                .clickable { shapeMode = m }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = m.label,
                                fontSize = 12.sp,
                                color = if (sel) colors.onPrimary else colors.onSurface,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text("背景填充（透明图或缩小时可见）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(IconBgMode.entries) { m ->
                        val sel = m == bgMode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) colors.primary else colors.surfaceVariant)
                                .clickable { bgMode = m }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = m.label,
                                fontSize = 12.sp,
                                color = if (sel) colors.onPrimary else colors.onSurface,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // 缩放与微调滑块
        Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("画面缩放", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("${(scale * 100).toInt()}%", fontSize = 13.sp, color = colors.primary)
                }
                Slider(
                    value = ((scale - 0.55f) / (1.60f - 0.55f)).coerceIn(0f, 1f),
                    onValueChange = { p -> scale = 0.55f + p * (1.60f - 0.55f) },
                )

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("水平位置", fontSize = 13.sp)
                    Text("${(offsetX * 100).toInt()}%", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                }
                Slider(
                    value = ((offsetX + 0.35f) / 0.70f).coerceIn(0f, 1f),
                    onValueChange = { p -> offsetX = -0.35f + p * 0.70f },
                )

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("垂直位置", fontSize = 13.sp)
                    Text("${(offsetY * 100).toInt()}%", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                }
                Slider(
                    value = ((offsetY + 0.35f) / 0.70f).coerceIn(0f, 1f),
                    onValueChange = { p -> offsetY = -0.35f + p * 0.70f },
                )

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "重置缩放与位置",
                    fontSize = 12.sp,
                    color = colors.primary,
                    modifier = Modifier
                        .align(Alignment.End)
                        .clickable {
                            scale = 1.0f
                            offsetX = 0.0f
                            offsetY = 0.0f
                        }
                        .padding(vertical = 4.dp),
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // 应用后刷新桌面开关
        Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("应用后立即刷新桌面", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = "重启桌面重载图标（约 0.5 秒），连改多个时可先关闭",
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = restartLauncher,
                    onCheckedChange = onRestartLauncherChange,
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // 底部主操作按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (app.isCustomized) {
                Button(
                    onClick = onRestore,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("还原默认图标")
                }
            }
            Button(
                onClick = {
                    val bmp = previewBitmap
                    if (bmp == null) {
                        Toast.makeText(context, "请先从相册选择一张图片", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    onApply(IconRenderer.toPngBytes(bmp))
                },
                modifier = Modifier.weight(1.4f),
                colors = ButtonDefaults.buttonColorsPrimary(),
                enabled = previewBitmap != null,
            ) {
                Text(
                    text = "应用此图标",
                    color = colors.onPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ActionPill(
    text: String,
    highlight: Boolean,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (highlight) colors.primary.copy(alpha = 0.14f) else colors.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (highlight) colors.primary else colors.onSurface,
        )
    }
}

/** 扫描所有带桌面入口的已安装应用（优先展示已自定义与应用名排序） */
private fun loadInstalledApps(context: android.content.Context, store: IconStore): List<InstalledAppItem> {
    val pm = context.packageManager
    val customized = store.getCustomizedPackages()
    val launchIntent = Intent(Intent.ACTION_MAIN, null).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
    }
    val resolves = pm.queryIntentActivities(launchIntent, PackageManager.MATCH_ALL)
    val seen = hashSetOf<String>()
    val result = ArrayList<InstalledAppItem>(resolves.size)

    for (ri in resolves) {
        val pkg = ri.activityInfo?.packageName ?: continue
        if (!seen.add(pkg)) continue
        val appInfo = ri.activityInfo.applicationInfo
        val isSys = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
            (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
        val label = ri.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
        val customBmp = if (pkg in customized) store.loadCustomBitmap(pkg) else null
        val bmp = customBmp ?: runCatching {
            IconRenderer.drawableToBitmap(ri.loadIcon(pm), size = 144)
        }.getOrElse {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        }
        result.add(
            InstalledAppItem(
                packageName = pkg,
                label = label,
                isSystem = isSys,
                isCustomized = pkg in customized,
                iconBitmap = bmp,
            )
        )
    }

    return result.sortedWith(
        compareByDescending<InstalledAppItem> { it.isCustomized }
            .thenBy { it.label.lowercase() }
    )
}
