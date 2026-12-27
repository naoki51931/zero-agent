package com.zeroagent.app

import android.view.accessibility.AccessibilityNodeInfo as N

private const val checkPage="ログイン後の表示先を再確認"
private const val manual="自動操作を終了して手動で続ける"
private const val stop="この操作を停止"

private suspend fun ChromeAssistService.observe(root:N?) {
    rootInActiveWindow=root
    val size=queue.size
    event()
    if(queue.size>size) queue.last().invoke()
}

suspend fun main() {
    val secret=N(forbidden=true,isEditable=true)
    val password=N(forbidden=true,isPassword=true)
    val normal=page(logout)
    val composer=page(N(isEditable=true,isFocused=true,hintText="Prompt"))
    var failures=0
    suspend fun case(name:String, expected:String=wait, step:String=editor,
                     input:Int=0, result:String="", reservation:String="", count:String="0",
                     test:suspend ChromeAssistService.()->Unit) {
        val c=ChromeAssistService()
        Count.reset()
        c.data.putAll(mapOf(state to step, since to System.now.toString(),
            "seaartPendingId" to "job","seaartPendingPrompt" to "fictional landscape prompt",
            "seaartImportReservation" to reservation,"seaartImagesInRound" to count,
            "seaartRepeatTotal" to "3","seaartRepeatCompleted" to "1"))
        val keys=listOf("seaartImportReservation","seaartImagesInRound","seaartRepeatTotal","seaartRepeatCompleted")
        val before=keys.map{c.data[it]}
        val start=c.data[since]
        c.observe(page(N("ログイン"),password,secret))
        check(c.data[state]==wait)
        c.showLoginHandoff()
        val available=c.loginPanel.actions.keys.containsAll(listOf(manual,stop,checkPage))
        c.test()
        val overwritten=before!=keys.map{c.data[it]}
        val reservationChanged=c.data["seaartImportReservation"]!=reservation
        val lines=c.loginPanel.lines.joinToString()
        val ok= c.data[state]==expected && c.data[since]==start &&
            !overwritten && Count.click+Count.generate+Count.read+Count.launch==0 &&
            Count.input==input && Count.other==input && lines.contains(result) &&
            (expected!=wait || !lines.contains("本人確認完了"))
        if(!ok) failures++
        println("$name ui=$available state=${c.data[state]} changed=$overwritten reservation=$reservationChanged getters=${Count.read} clicks=${Count.click} inputs=${Count.input} other=${Count.other} generate=${Count.generate} intents=${Count.launch} ok=$ok")
    }
    fun ChromeAssistService.tap(key:String)=loginPanel.actions[key]?.invoke()
    case("return",result="表示先候補") {
        tap(checkPage); observe(normal); showLoginHandoff()
    }
    case("checkThenManual","",result="手動") {
        tap(checkPage); observe(normal); showLoginHandoff(); tap(manual); observe(composer)
    }
    case("loginStillVisible",result="未確認") {
        tap(checkPage); observe(page(N(forbidden=true),secret,password)); showLoginHandoff()
    }
    case("noEvent",result="確認できません") {
        tap(checkPage); showLoginHandoff()
    }
    case("twice",result="表示先候補") {
        tap(checkPage); tap(checkPage); observe(normal); observe(page(logout,address="https://else.invalid/")); showLoginHandoff()
    }
    case("manual","",result="手動") { tap(manual); observe(composer) }
    case("stop","") { tap(stop); observe(normal) }
    case("duplicate","") {
        val old=loginPanel.actions[manual]; old?.invoke(); old?.invoke(); observe(composer)
    }
    case("prompt","awaiting_prompt_confirmation",input=1) {
        actions[1]()
        data[state]=editor; observe(composer)
    }
    case("foreign",result="確認できません") {
        tap(checkPage); observe(page(secret,address="https://else.invalid/seaart.ai")); showLoginHandoff()
    }
    case("missing",result="確認できません") { tap(checkPage); observe(null); showLoginHandoff() }
    case("locked",result="確認できません") {
        tap(checkPage); lock.isDeviceLocked=true; observe(normal); showLoginHandoff()
    }
    case("changed",result="確認できません") {
        tap(checkPage); onRoot={rootInActiveWindow=page(N("OTP"))}; observe(normal); showLoginHandoff()
    }
    case("noProof") { tap(checkPage); observe(page(logout)); observe(composer) }
    case("paid",step="awaiting_generate") {
        tap(checkPage); observe(page(logout,N("生成する"),N("生成結果"))); observe(composer)
    }
    case("download","generation_result_unknown","awaiting_download") { tap(manual); observe(normal) }
    case("copy","download_result_unknown",reservation="reserved",count="2") {
        tap(manual); actions[0](); observe(composer)
    }
    case("partial","generation_result_unknown",count="2") {
        tap(stop); actions[0]()
    }
    case("oldStopCopy","download_result_unknown",reservation="reserved",count="2") {
        actions[1](); actions[0]()
    }
    case("oldStopPartial","generation_result_unknown",count="2") {
        actions[1](); actions[0]()
    }
    case("oldStopLate","") { event(); actions[1](); queue.last().invoke() }
    case("paused") {
        val old=loginPanel.actions[manual]; pauseActivity(); old?.invoke()
    }
    case("changedStep") { data[resume]="awaiting_download"; tap(manual) }
    case("changedGen") { data["seaartAuthEpoch"]="other"; tap(manual) }
    case("oldJob") { data["seaartPendingId"]="other"; tap(manual) }
    case("unknown",unknown) { data[state]=unknown; tap(checkPage); tap(manual); observe(normal) }
    case("late","") { tap(checkPage); event(); tap(stop); queue.last().invoke() }
    case("rotate") {
        val old=loginPanel.actions[manual]; showLoginHandoff(); old?.invoke()
    }
    case("reconnect") {
        val old=loginPanel.actions[manual]; tap(checkPage); reconnect(); old?.invoke(); observe(normal)
    }
    case("aba") {
        val old=loginPanel.actions[manual]
        data[state]=editor
        observe(page(N("ログイン"),secret)); old?.invoke()
    }
    case("expired","") { System.now+=900001; tap(checkPage) }
    case("expiredPaid","generation_result_unknown","awaiting_download") {
        System.now+=900001; tap(manual)
    }
    case("deadline","") { System.now=data[since]!!.toLong()+900000; tap(manual) }
    case("restored") {
        data.remove("seaartAuthEpoch"); tap(checkPage); observe(normal); showLoginHandoff()
        check(!loginPanel.lines.joinToString().contains("表示先候補"))
    }
    println("manualFailures=$failures")
    check(failures==0)
}
