package com.magpie.yingtao.core.float

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.magpie.yingtao.core.gateway.gatewayServer
import com.magpie.yingtao.core.store.gatewaySettings

/**
 * 悬浮窗：显示本地网关地址 + 端口与运行状态，可拖动。
 */
object FloatingWindowManager {
    private var view: View? = null
    private var params: WindowManager.LayoutParams? = null

    @SuppressLint("SetTextI18n")
    fun show(context: Context) {
        if (view != null) return
        if (!Settings.canDrawOverlays(context)) return
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val ctx = context.applicationContext
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
            setBackgroundColor(0xCC1B1B1F.toInt())
        }
        val title = TextView(ctx).apply {
            text = "樱桃网关"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val address = TextView(ctx).apply {
            text = gatewayServer.address
            setTextColor(0xFF90CAF9.toInt())
            textSize = 12f
        }
        val status = TextView(ctx).apply {
            text = if (gatewaySettings.keyEnabled) "密钥已启用" else "密钥未启用"
            setTextColor(0xFFB0BEC5.toInt())
            textSize = 11f
        }
        container.addView(title)
        container.addView(address)
        container.addView(status)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(ctx, 16)
            y = dp(ctx, 160)
        }
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (event.rawX - touchX).toInt()
                    lp.y = startY + (event.rawY - touchY).toInt()
                    runCatching { wm.updateViewLayout(container, lp) }
                    true
                }
                else -> false
            }
        }
        runCatching { wm.addView(container, lp) }
        view = container
        params = lp
    }

    fun hide() {
        val v = view ?: return
        runCatching {
            val wm = v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeView(v)
        }
        view = null
        params = null
    }

    fun isShowing(): Boolean = view != null

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
