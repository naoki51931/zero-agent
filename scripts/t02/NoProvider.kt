package com.zeroagent.app

import android.view.accessibility.AccessibilityNodeInfo as N

// Same service capabilities as the APK. No simulated owner-confirmation interface.
suspend fun main() {
    val pages=listOf(page(logout),page(N("Sign out")),page(N("Logout")),
        page(logout,N("認証済みバッジ")),page(logout,address="seaart.ai/ja/"),
        page(logout,address="seaart.ai/zh-CN/"),page(logout,N(forbidden=true,isEditable=true)))
    for ((index,root) in pages.withIndex()) {
        Count.reset()
        val service=ChromeAssistService()
        val step=if(index in 4..5) create else editor
        service.data.putAll(mapOf(state to wait,resume to step,since to System.now.toString(),
            "seaartResumeSince" to System.now.toString(),"seaartPendingId" to "job"))
        service.rootInActiveWindow=root
        service.event()
        service.queue.last().invoke()
        check(service.data[state]==wait && service.data[resume]==step &&
            service.data["seaartLastError"].orEmpty().contains("保留"))
        check(Count.read+Count.input+Count.click+Count.other+Count.launch==0)
    }
    println("noProviderHeld=${pages.size}")
}
