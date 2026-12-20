package com.magpie.yingtao.core.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.magpie.yingtao.core.store.gatewaySettings

/** 开机或应用更新后，如已开启“开机自启网关”，自动启动前台服务。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!gatewaySettings.autoStart) return
        GatewayService.start(context)
    }
}
