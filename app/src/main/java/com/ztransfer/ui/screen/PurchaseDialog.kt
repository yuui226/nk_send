package com.ztransfer.ui.screen

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.ztransfer.ui.util.AppDialog
import com.ztransfer.ui.util.landscapeControlInsets
import com.ztransfer.BuildConfig
import com.ztransfer.R
import com.ztransfer.license.LicenseManager
import com.ztransfer.license.OrderFailureAction
import com.ztransfer.license.PaymentQrSource
import com.ztransfer.license.hasUsableLockedPrice
import com.ztransfer.license.nextOrderRetryDelay
import com.ztransfer.license.orderFailureAction
import com.ztransfer.license.paymentQrSource
import com.ztransfer.license.shouldCreateSelectedOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ztransfer.ui.theme.AppTheme

/** 把支付链接画成二维码位图(白底黑码,四周留白便于识别)。 */
private fun encodeQr(text: String, sizePx: Int): Bitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to 1,
        EncodeHintType.CHARACTER_SET to "UTF-8",
    )
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    Bitmap.createBitmap(m.width, m.height, Bitmap.Config.RGB_565).apply {
        for (x in 0 until m.width) for (y in 0 until m.height) {
            setPixel(x, y, if (m[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
        }
    }
}.getOrNull()

/** 存二维码到系统相册。成功返回 true;失败(如低版本无写权限)返回 false,由 UI 引导改用截图。 */
private fun saveToGallery(context: Context, bitmap: Bitmap, name: String): Boolean = runCatching {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures")
        }
    }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: return false
    context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ?: return false
    true
}.getOrDefault(false)

/**
 * 购买对话框:下单 → 把手机端支付链接画成二维码 → 用户存相册/截图后用微信扫一扫(相册)付款
 * → 轮询到账 → 自动激活。
 *
 * 版面只服务一件事:【把这张码递进微信】。用户马上要离开本页去微信,所以屏上只留
 * 金额(确认付多少)、码(主角,唯一亮处)、一个动作(保存)、一句下一步(去微信怎么扫)。
 * 关闭只放右上角叉号:待支付时底部若有"取消",指头正要去点保存/截图,极易误触。
 *
 * ★ 为什么"扫自己屏幕上的码"能成(虎皮椒文档 https://www.xunhupay.com/doc/api/pay.html):
 *   手机端要用 `url`(而非 PC 端的 `url_qrcode`)。`url` 是个分发页:在微信里打开会自动跳
 *   JSAPI 付款页。所以把 `url` 编成二维码后,它是【普通 https 网址码】——微信允许从相册扫
 *   普通网址码(只有 weixin:// 收款码才被禁),扫开即在微信内付款。
 *   我们自己画码而不是塞它的 H5 页:排版自己说了算,还能一键存相册。
 *
 * 本地存有未走完的旧单时自动续上；应用级恢复还会在启动、回前台和网络恢复时补完，
 * 不再依赖本弹窗存活。旧服务端没有随查单返回 token 时，激活请求会退避重试。
 */
@Composable
fun PurchaseDialog(
    onDismiss: () -> Unit,
    onCelebrate: () -> Unit = {},
    onHoldCameraWifi: (Boolean) -> Unit = {},
    product: LicenseManager.ProductId,
    // 年费续费时请求现有码延期；选择永久版时服务端仍按独立商品另发永久码。
    // 成败文案以【服务器回的 renew】为准。
    renew: Boolean = false,
) {
    val colors = AppTheme.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val pricing by LicenseManager.pricing.collectAsState()

    // 购买期间主动断开相机(CameraViewModel.holdCameraWifi):关闭 PTP 会话让相机
    // 自行关掉 Wi-Fi 热点,并松开 requestNetwork 占用——相机热点没有外网,不断开则
    // 我们下单和微信付款都联不上网。弹窗关闭时握回来,相机由既有的自动重连接管。
    DisposableEffect(Unit) {
        onHoldCameraWifi(false)
        onDispose { onHoldCameraWifi(true) }
    }

    var order by remember { mutableStateOf<String?>(null) }
    var payUrl by remember { mutableStateOf<String?>(null) }   // 手机端支付链接(虎皮椒 url)
    var payQr by remember { mutableStateOf<String?>(null) }     // 支付平台生成的二维码图片地址
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var saved by remember { mutableStateOf(false) }
    // 存相册失败单独记,不能并进 error(见下方保存按钮处的注释)
    var saveFailed by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf<String?>(null) }
    var paidOrder by remember { mutableStateOf<LicenseManager.OrderResult.Paid?>(null) }
    var activated by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var productMismatch by remember { mutableStateOf(false) }
    var expired by remember { mutableStateOf(false) }    // 超 5 分钟未支付 → 提示重新发起
    var refreshKey by remember { mutableStateOf(0) }     // 递增重试当前流程；优先查已有订单
    var paidRenew by remember { mutableStateOf(false) }  // 服务器判定的续费单 → 成功页说"续费成功"
    var paidProduct by remember { mutableStateOf(product) }
    var copied by remember { mutableStateOf(false) }
    // 本单锁定的实收价(分)。头部报的是它,不是缓存的展示价——展示价可能过时
    // (App 常连着相机热点拉不到新价),而这个数是服务器建单时现读的,扫出来的码就是它。
    var orderPriceFen by remember { mutableStateOf(0) }

    // 建单/续单:首次先恢复本地旧单。只要旧单仍有可支付入口就绝不覆盖；商品不同则提示
    // 用户先处理旧单。旧入口失效后才创建新单，避免付款后丢失唯一的本地查单凭证。
    LaunchedEffect(refreshKey, product) {
        expired = false; saved = false; saveFailed = false; qr = null
        if (code == null) {
            error = null
            productMismatch = false
            order = null
            payUrl = null
            payQr = null
            orderPriceFen = 0
            paidProduct = product
            paidRenew = false
            paidOrder = null
        }
        // 付款全流程都要外网。相机 Wi-Fi 已在 DisposableEffect 中释放；健康检查会在
        // 同一个 2 秒窗口内容纳默认网络切回蜂窝的短暂过渡，并真实验证授权服务器可达。
        if (!LicenseManager.waitForServerReachability()) {
            error = R.string.err_purchase_no_network
            return@LaunchedEffect
        }
        val resumed = LicenseManager.pendingOrder()
        val recovered = if (resumed != null) {
            LicenseManager.orderStatus(resumed.order, wantUrl = true)
        } else {
            null
        }
        // 刻意按“当前选择的商品”恢复：同商品且二维码有效才续用；年费↔永久切换必须
        // 新建所选商品的订单。不要改成无条件保护任意旧二维码，详见 shouldCreateSelectedOrder。
        val r: LicenseManager.OrderResult? = if (recovered == null ||
            (recovered is LicenseManager.OrderResult.Failed && recovered.err == "NOT_FOUND") ||
            (recovered is LicenseManager.OrderResult.Pending &&
                shouldCreateSelectedOrder(
                    selectedProduct = product,
                    recoveredProduct = recovered.product,
                    hasPaymentSource = recovered.payUrl != null || recovered.payQr != null,
                ))
        ) {
            LicenseManager.createOrder(product, renew)
        } else {
            recovered
        }
        if (r is LicenseManager.OrderResult.Pending && r.product != product) {
            productMismatch = true
            error = R.string.err_purchase_failed
            return@LaunchedEffect
        }
        when (r) {
            is LicenseManager.OrderResult.Pending -> {
                if (!hasUsableLockedPrice(r.priceFen)) {
                    error = R.string.err_purchase_price_missing
                    return@LaunchedEffect
                }
                order = r.order
                payUrl = r.payUrl
                payQr = r.payQr
                paidRenew = r.renew
                paidProduct = r.product
                orderPriceFen = r.priceFen
            }
            is LicenseManager.OrderResult.Paid -> {
                order = r.order
                code = r.code
                paidOrder = r
                paidRenew = r.renew
                paidProduct = r.product
                orderPriceFen = r.priceFen
            }
            LicenseManager.OrderResult.Unreachable -> error = R.string.err_purchase_unreachable
            is LicenseManager.OrderResult.Failed -> {
                if (r.err == "PENDING_OTHER_PRODUCT" || r.err == "BAD_PRODUCT") {
                    productMismatch = true
                    error = R.string.err_purchase_failed
                } else {
                    error = R.string.err_purchase_failed
                }
            }
            null -> Unit
        }
    }

    // 画码(编码在后台线程,别卡住动画)
    LaunchedEffect(payUrl, payQr) {
        val rendered = when (paymentQrSource(payUrl, payQr)) {
            PaymentQrSource.ENCODE_PAY_URL -> {
                val u = payUrl ?: return@LaunchedEffect
                withContext(Dispatchers.Default) { encodeQr(u, 720) }
            }
            PaymentQrSource.DOWNLOAD_PAY_QR -> {
                val u = payQr ?: return@LaunchedEffect
                LicenseManager.fetchBytes(u)?.let { bytes ->
                    withContext(Dispatchers.Default) {
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                }
            }
            PaymentQrSource.NONE -> return@LaunchedEffect
        }
        if (rendered == null) {
            error = R.string.err_purchase_qr_failed
        } else {
            qr = rendered
        }
    }

    // 支付链接 5 分钟有效期:到点未支付就标记过期,引导重新发起。
    LaunchedEffect(order) {
        if (order != null && code == null) {
            delay(5 * 60_000)
            if (code == null) expired = true
        }
    }

    // 轮询到账 → 自动激活。过期即停止轮询,不再空打死单。
    LaunchedEffect(order, paidOrder) {
        val o = order ?: return@LaunchedEffect
        var retryDelayMs = 2_000L
        while (code == null && !expired && error == null) {
            delay(retryDelayMs)
            val r = LicenseManager.orderStatus(o)
            when {
                r is LicenseManager.OrderResult.Pending && r.product != product -> {
                    productMismatch = true
                    error = R.string.err_purchase_failed
                }
                r is LicenseManager.OrderResult.Paid -> {
                    code = r.code
                    paidOrder = r
                    paidRenew = r.renew
                    paidProduct = r.product
                    orderPriceFen = r.priceFen
                    retryDelayMs = 2_000L
                }
                r is LicenseManager.OrderResult.Failed -> {
                    when (orderFailureAction(r.err)) {
                        OrderFailureAction.PRODUCT_MISMATCH -> {
                            productMismatch = true
                            error = R.string.err_purchase_failed
                        }
                        OrderFailureAction.TERMINAL -> error = R.string.err_purchase_failed
                        OrderFailureAction.RETRY -> {
                            // Keep an already displayed QR visible across temporary server failures.
                            retryDelayMs = nextOrderRetryDelay(retryDelayMs)
                        }
                    }
                }
                r is LicenseManager.OrderResult.Unreachable -> {
                    // Mobile networks often switch just after leaving the camera hotspot.
                    // A transient miss must not replace a valid payment QR with an error page.
                    retryDelayMs = nextOrderRetryDelay(retryDelayMs)
                }
                r is LicenseManager.OrderResult.Pending -> {
                    if (r.priceFen > 0) orderPriceFen = r.priceFen
                    retryDelayMs = 2_000L
                }
            }
        }
        val paid = paidOrder ?: return@LaunchedEffect
        var activationRetryDelayMs = 2_000L
        while (!activated) {
            when (LicenseManager.completePaidOrder(paid, BuildConfig.VERSION_NAME)) {
                LicenseManager.ActivationResult.Success -> {
                    activated = true
                }
                LicenseManager.ActivationResult.Unreachable -> {
                    delay(activationRetryDelayMs)
                    activationRetryDelayMs = nextOrderRetryDelay(activationRetryDelayMs)
                }
                is LicenseManager.ActivationResult.Rejected -> {
                    // 当前服务端的付款与绑定已原子完成；若仍被明确拒绝，属于异常状态。
                    code = null
                    paidOrder = null
                    error = R.string.err_purchase_activation_failed
                    return@LaunchedEffect
                }
            }
        }
    }

    // 关闭统一走右上角叉号:成功后关闭顺带放烟花(与"完成"同一动作)。
    val close: () -> Unit = { if (activated) onCelebrate() else onDismiss() }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_600)
            copied = false
        }
    }
    // 待支付期锁掉点外部/返回手势:用户正要去截图或切微信,误触就白等一场。
    val dismissible = activated || code != null || error != null
    AppDialog(
        // 成功页没有右上角叉号；点外部、系统返回与“完成”统一关闭并触发庆祝。
        onDismissRequest = close,
        properties = DialogProperties(
            dismissOnBackPress = dismissible,
            dismissOnClickOutside = dismissible,
            usePlatformDefaultWidth = !activated,
        )
    ) {
        if (activated) {
            val newSubExp = remember(activated) { LicenseManager.subExpiresAtSec() }
            PurchaseSuccessContent(
                title = if (paidRenew && newSubExp > 0L) {
                    stringResource(R.string.purchase_renewed, formatSubDate(newSubExp))
                } else {
                    stringResource(R.string.purchase_activated)
                },
                activationCode = code ?: LicenseManager.purchasedCode(),
                copied = copied,
                onCopy = { codeToCopy ->
                    clipboard.setText(AnnotatedString(codeToCopy))
                    copied = true
                },
                onCelebrate = onCelebrate,
            )
            return@AppDialog
        }
        Surface(
            color = colors.glassSurfaceHeavy,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box {
                // 与解锁弹窗同款毛玻璃高光,两屏是同一流程的上下文
                Box(
                    Modifier
                        .matchParentSize()
                        .background(Brush.verticalGradient(listOf(colors.glassSheen, Color.Transparent)))
                )
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp)
                ) {
                    // 付款页头部保留价格、支付说明和关闭入口。
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            if (qr != null && code == null) {
                                if (orderPriceFen > 0) {
                                    Text(
                                        if (paidProduct == LicenseManager.ProductId.ANNUAL) {
                                            stringResource(
                                                R.string.purchase_locked_annual,
                                                LicenseManager.formatPrice(orderPriceFen),
                                                pricing.annual.periodDays,
                                            )
                                        } else {
                                            stringResource(
                                                R.string.purchase_locked_lifetime,
                                                LicenseManager.formatPrice(orderPriceFen),
                                            )
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                        fontSize = 20.sp,
                                        lineHeight = 26.sp,
                                        fontWeight = FontWeight.Bold,
                                        // 与解锁弹窗的定价同一个金色:同一笔钱,视觉接得上
                                        color = colors.accentYellow
                                    )
                                    Spacer(Modifier.height(4.dp))
                                }
                                Text(
                                    stringResource(R.string.purchase_wechat_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = close, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.cd_close),
                                tint = colors.onSurfaceVariant
                            )
                        }
                    }

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        when {
                            // 到账后等待自动激活，证书生效后再显示成功页。
                            code != null -> {
                                CircularProgressIndicator(
                                    color = colors.accentYellow,
                                    modifier = Modifier.size(38.dp),
                                    strokeWidth = 3.dp,
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    stringResource(R.string.activating),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }

                            // ---- 出错(多为没外网):说明 + 重试 ----
                            error != null -> {
                                Spacer(Modifier.height(8.dp))
                                if (error == R.string.err_purchase_no_network) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(colors.accentOrange.copy(alpha = 0.10f))
                                            .border(
                                                1.dp,
                                                colors.accentOrange.copy(alpha = 0.30f),
                                                RoundedCornerShape(14.dp),
                                            )
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.WifiOff,
                                            contentDescription = null,
                                            tint = colors.accentOrange,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.size(10.dp))
                                        Text(
                                            stringResource(error!!),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.accentOrange,
                                            textAlign = TextAlign.Start,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                } else {
                                    Text(
                                        stringResource(error!!),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.accentOrange,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                GlassButton(
                                    shape = RoundedCornerShape(14.dp),
                                    panel = true,
                                    contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
                                    onClick = {
                                        if (productMismatch) onDismiss()
                                        else {
                                            error = null
                                            refreshKey++
                                        }
                                    }
                                ) {
                                    Text(
                                        stringResource(
                                            if (productMismatch) R.string.purchase_back_to_plans
                                            else R.string.retry
                                        ),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.accentBlue
                                    )
                                }
                            }

                            // ---- 超时:重新发起 ----
                            expired -> {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    stringResource(R.string.purchase_qr_expired),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.accentOrange
                                )
                                Spacer(Modifier.height(12.dp))
                                GlassButton(
                                    shape = RoundedCornerShape(14.dp),
                                    panel = true,
                                    contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
                                    onClick = {
                                        LicenseManager.clearPendingOrder(order)
                                        order = null
                                        payUrl = null
                                        payQr = null
                                        refreshKey++
                                    }
                                ) {
                                    Text(
                                        stringResource(R.string.purchase_qr_refresh),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.accentBlue
                                    )
                                }
                            }

                            // ---- 主角:码。全屏唯一的亮处,不加任何装饰,扫得出最重要 ----
                            qr != null -> {
                                Spacer(Modifier.height(14.dp))
                                // 码底必须是纯白(扫得出优先,不随主题变)。但浅色主题下白卡会糊在
                                // 浅玻璃面板上,故补一圈与对比表同族的描边把边界界定出来;深色下它很淡,不碍事。
                                val qrShape = RoundedCornerShape(16.dp)
                                BoxWithConstraints(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val qrSize = (maxWidth - 24.dp).coerceIn(180.dp, 232.dp)
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Box(
                                            Modifier
                                                .clip(qrShape)
                                                .background(Color.White)
                                                .border(1.dp, colors.glassPanelBorder, qrShape)
                                                .padding(12.dp)
                                        ) {
                                            Image(
                                                bitmap = qr!!.asImageBitmap(),
                                                contentDescription = null,
                                                // 码是位图，放大用最近邻保持模块边缘锐利。
                                                filterQuality = FilterQuality.None,
                                                modifier = Modifier.size(qrSize)
                                            )
                                        }
                                        Spacer(Modifier.height(12.dp))
                                        // 操作提示与二维码图片同宽；窄屏或大字体下自然换行。
                                        Text(
                                            stringResource(
                                                if (saveFailed) R.string.purchase_save_failed
                                                else R.string.purchase_scan_hint
                                            ),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (saveFailed) {
                                                colors.accentOrange
                                            } else {
                                                colors.onBackground
                                            },
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.width(qrSize),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(16.dp))
                                // 唯一动作
                                GlassButton(
                                    shape = RoundedCornerShape(14.dp),
                                    panel = true,
                                    contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
                                    onClick = {
                                        scope.launch {
                                            val b = qr ?: return@launch
                                            val ok = withContext(Dispatchers.IO) {
                                                saveToGallery(context, b, "ZTransfer-pay-${System.currentTimeMillis()}")
                                            }
                                            saved = ok
                                            saveFailed = !ok
                                        }
                                    }
                                ) {
                                    Text(
                                        stringResource(
                                            if (saved) R.string.purchase_saved else R.string.purchase_save_qr
                                        ),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontSize = 16.sp,
                                        lineHeight = 22.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (saved) colors.statusConnected else colors.accentBlue
                                    )
                                }
                                // 存不进相册就让他截图——但码必须还在屏幕上,否则"请改用截图"是句空话。
                                // 保存失败仍只切换二维码下方的提示，不进入会替换二维码的 error 分支。
                            }

                            // ---- 建单/画码中 ----
                            else -> {
                                Spacer(Modifier.height(24.dp))
                                CircularProgressIndicator(color = colors.accentBlue)
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    stringResource(R.string.purchase_loading),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                                Spacer(Modifier.height(24.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Shared success panel for purchases, renewals and the settings preview. */
@Composable
private fun PurchaseSuccessContent(
    title: String,
    activationCode: String?,
    copied: Boolean,
    onCopy: (String) -> Unit,
    onCelebrate: () -> Unit,
) {
    val colors = AppTheme.colors
    val landscape = LocalAdaptiveLayoutMetrics.current.isLandscape
    BoxWithConstraints(
        modifier = Modifier.widthIn(max = 444.dp).fillMaxWidth()
            .windowInsetsPadding(landscapeControlInsets())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        val compact = landscape || maxHeight < 380.dp
        val spacing = if (compact) 10.dp else 14.dp
        Surface(
            color = colors.glassSurfaceHeavy,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        ) {
            Box {
                Box(
                    Modifier.matchParentSize()
                        .background(Brush.verticalGradient(listOf(colors.glassSheen, Color.Transparent))),
                )
                Column(Modifier.padding(horizontal = 14.dp, vertical = spacing)) {
                    // Keep completion visible when very short windows or accessibility fonts need scrolling.
                    Column(
                        modifier = Modifier.weight(1f, fill = false).fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "🎉",
                                fontSize = 36.sp,
                                lineHeight = 40.sp,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            Text(
                                title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.onBackground,
                                textAlign = TextAlign.Center,
                            )
                        }
                        if (activationCode != null) {
                            PurchaseActivationCode(activationCode, copied, onCopy)
                            PurchaseActivationInstructions()
                        }
                    }
                    Spacer(Modifier.height(spacing))
                    GlassButton(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                        panel = true,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        onClick = onCelebrate,
                    ) {
                        Text(
                            stringResource(
                                if (activationCode != null) R.string.purchase_saved_and_done else R.string.purchase_done,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.accentBlue,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PurchaseActivationCode(
    code: String,
    copied: Boolean,
    onCopy: (String) -> Unit,
) {
    val colors = AppTheme.colors
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.purchase_activation_code_keep_title),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = colors.onBackground,
            textAlign = TextAlign.Center,
        )
        val shape = RoundedCornerShape(14.dp)
        val controlHeight = 50.dp
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.align(Alignment.CenterVertically)
                    .heightIn(min = controlHeight)
                    .background(colors.onBackground.copy(alpha = 0.045f), shape)
                    .border(1.dp, colors.glassPanelBorder, shape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    code,
                    style = MaterialTheme.typography.titleLarge,
                    fontSize = 24.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 0.4.sp,
                    color = colors.onBackground,
                    textAlign = TextAlign.Center,
                )
            }
            GlassButton(
                onClick = { onCopy(code) },
                modifier = Modifier.align(Alignment.CenterVertically)
                    .widthIn(min = 84.dp).heightIn(min = controlHeight),
                shape = shape,
                panel = true,
                surfaceColor = colors.accentBlue,
                showSheen = false,
                showOutline = false,
                preserveContentColors = true,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    stringResource(if (copied) R.string.code_copied else R.string.copy_code),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onAccent,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun PurchaseActivationInstructions() {
    val colors = AppTheme.colors
    val instructions = LocalContext.current.resources.getText(R.string.purchase_activation_code_keep)
    Text(
        text = buildAnnotatedString { appendHighlightedText(instructions, colors.accentBlue) },
        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
        color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * Debug 专用视觉预览弹窗：仅用于查看购买成功弹窗排版与关闭后的庆祝烟花动画，
 * 不触发下单、联网、断相机 Wi-Fi，也不会修改任何授权状态。
 */
@Composable
internal fun PurchaseSuccessPreviewDialog(
    onCelebrate: () -> Unit,
    previewCode: String = "ZT-DEMO-8888",
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_600)
            copied = false
        }
    }
    AppDialog(
        onDismissRequest = onCelebrate,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        PurchaseSuccessContent(
            title = stringResource(R.string.purchase_activated),
            activationCode = previewCode,
            copied = copied,
            onCopy = { codeToCopy ->
                clipboard.setText(AnnotatedString(codeToCopy))
                copied = true
            },
            onCelebrate = onCelebrate,
        )
    }
}
