package com.zeroagent.app

import android.view.accessibility.AccessibilityNodeInfo as N

private suspend fun ChromeAssistService.deliver() {
    val size = queue.size
    event()
    if (queue.size > size) queue.last().invoke()
}

suspend fun main() {
    var failures = 0
    val prompt = N(isEditable=true, isFocused=true, hintText="Prompt")
    val secret = N(isEditable=true, forbidden=true)
    val good = page(logout)
    suspend fun scenario(
        name:String, screen:N?=good, expected:String=wait, owner:Boolean=false,
        from:String=wait, step:String=editor, input:Int=0, resumes:Int=if(expected==editor && from==wait) 1 else 0,
        perform:suspend ChromeAssistService.()->Unit={ deliver() }
    ) {
        Count.reset()
        val c = ChromeAssistService()
        val start = System.now.toString()
        c.data.putAll(mapOf(state to from, resume to step, since to start, "seaartResumeSince" to start,
            "seaartPendingId" to "job", "seaartPendingPrompt" to "fictional landscape prompt"))
        c.rootInActiveWindow=screen
        c.proof={ it===screen && owner }
        c.perform()
        val actual=c.data[state]
        val n=c.data["seaartActionLog"].orEmpty().split("authenticated UI detected").size-1
        val ok=actual==expected && c.data[resume]==(if(expected==wait) step else "") &&
            c.data[since]==start && Count.read+Count.click+Count.launch+Count.generate==0 &&
            Count.input==input && Count.other==input && n==resumes
        if(!ok) failures++
        println("$name $actual / ${c.data[resume]} resumes=$n getters=${Count.read} clicks=${Count.click} inputs=${Count.input} other=${Count.other} generate=${Count.generate} intents=${Count.launch} ok=$ok")
    }
    scenario("owner",expected=editor,owner=true)
    scenario("language",page(N("Logout"),address="seaart.ai/en/create/image"),editor,true)
    scenario("localeHome",page(logout,address="https://seaart.ai/zh-CN/"),create,true,step=create,resumes=1)
    scenario("badge",page(N("認証済みバッジ"),logout),editor,true)
    scenario("error",page(N("認証エラー"),logout),owner=true)
    scenario("persisting",page(N("認証中"),logout),owner=true)
    scenario("password",page(N(isPassword=true,forbidden=true),logout),owner=true)
    scenario("hintMissing",page(secret,logout),owner=true)
    scenario("hintlessEditor",page(N(isEditable=true,isFocused=true),logout),owner=true)
    scenario("short",page(logout,address="www.seaart.ai"),owner=true)
    scenario("ellipsis",page(logout,address="seaart.ai/ja/cre…"),owner=true)
    scenario("collapsed",N(kids=listOf(N(className="android.webkit.WebView",kids=listOf(logout)))),owner=true)
    scenario("other",page(logout,address="https://else.invalid/seaart.ai/ja/create/image"),owner=true)
    scenario("editing",page(logout,focused=true),owner=true)
    fun web(shown:Boolean)=N(className="android.webkit.WebView",isVisibleToUser=shown,kids=listOf(logout))
    val bar=N(url,viewIdResourceName="com.android.chrome:id/url_bar")
    scenario("tabs",N(kids=listOf(bar,web(true),web(true))),owner=true)
    scenario("hiddenTab",N(kids=listOf(bar,web(false),N(className="android.webkit.WebView"))),owner=true)
    scenario("inactiveBar",N(kids=listOf(N(url,isEditable=true,viewIdResourceName="com.android.chrome:id/url_bar"),
        web(true))),editor,true)
    scenario("readOnlyAuth",page(N(forbidden=true,className="android.widget.EditText"),logout),owner=true)
    scenario("mixedBadge",page(N("認証済みバッジ 認証エラー"),logout),owner=true)
    scenario("oldMarker",page(N("ログアウト",fresh=false)),owner=true)
    scenario("disabled",page(N("ログアウト",isEnabled=false)),owner=true)
    scenario("noProof")
    scenario("otherAccount") { data["seaartLastError"]="未確認"; deliver() }
    scenario("staleRoot",N(fresh=false,kids=good.kids),owner=true)
    scenario("locked",owner=true) { lock.isDeviceLocked=true; deliver() }
    scenario("keyguard",owner=true) { lock.isKeyguardLocked=true; deliver() }
    scenario("googleReturn",expected=editor,owner=true) {
        rootInActiveWindow=page(secret,address="https://accounts.google.invalid/")
        deliver(); check(data[state]==wait)
        rootInActiveWindow=good; deliver()
    }
    scenario("twoEvents",expected=editor,owner=true) {
        event(); event(); queue.last().invoke(); deliver()
    }
    scenario("midReadChange",owner=true) {
        onRoot={ rootInActiveWindow=page(N("ログイン"),secret) }; deliver()
    }
    scenario("stopDuring",expected="",owner=true) {
        onRoot={ actions[1]() }; deliver()
    }
    scenario("unknownDuring",expected=unknown,owner=true) {
        onRoot={ data[state]=unknown; data[resume]="" }; deliver()
    }
    val staleLogout=N("ログアウト")
    scenario("stopAtMarker",page(staleLogout),"",true) {
        staleLogout.onText={ actions[1]() }; deliver()
    }
    scenario("unknownAtMarker",page(staleLogout),unknown,true) {
        staleLogout.onText={ data[state]=unknown; data[resume]="" }; deliver()
    }
    scenario("swappedJob",owner=true) {
        event(); tick={ data["seaartPendingId"]="second" }; queue.last().invoke()
    }
    scenario("afterValid",page(logout,prompt),"awaiting_prompt_confirmation",true,input=1,resumes=1) {
        deliver(); deliver()
    }
    scenario("postChange",expected=editor,owner=true) {
        deliver(); rootInActiveWindow=page(prompt); deliver()
    }
    scenario("postOTP",owner=true,resumes=1) {
        deliver(); rootInActiveWindow=page(prompt,N("OTP"),logout); deliver()
    }
    scenario("postLock",expected=editor,owner=true) {
        deliver(); lock.isDeviceLocked=true; rootInActiveWindow=page(prompt); deliver()
    }
    scenario("noEvent",owner=true) {}
    scenario("missedEventPoll",expected=editor,owner=true) {
        rootInActiveWindow=null; deliver(); rootInActiveWindow=good
        // Deliver one polling tick, then end the simulated service lifetime.
        var ticks=0
        tick={ ticks++ }
        try { queue.first().invoke() } catch (_: EndPoll) {}
        check(ticks==1)
    }
    scenario("reconnect",owner=false) { reconnect(); deliver() }
    scenario("reconnectExpired",expected="generation_result_unknown",step="awaiting_download") {
        System.now+=900001; reconnect()
    }
    scenario("restartUnknown",expected=unknown,from=unknown,step="") { reconnect(); deliver() }
    scenario("stopLate",expected="",owner=true) { event(); actions[1](); queue.last().invoke() }
    scenario("normalPrompt",page(prompt),"awaiting_prompt_confirmation",false,editor,"",1)
    scenario("paid",page(logout,N("生成する"),N("生成結果")),owner=true,step="awaiting_generate")
    println("continuityFailures=$failures")
    check(failures==0)
}
class EndPoll:RuntimeException()
