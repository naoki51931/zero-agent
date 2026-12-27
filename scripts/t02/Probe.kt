package com.zeroagent.app
import android.view.accessibility.AccessibilityNodeInfo as N

object Count {
    var read=0; var click=0; var input=0; var other=0; var generate=0; var launch=0
    fun reset() { read=0; click=0; input=0; other=0; generate=0; launch=0 }
}
const val state="seaartPendingState"
const val resume="seaartResumeState"
const val since="seaartPendingSince"
const val wait="awaiting_user_login"
const val editor="awaiting_editor"
const val create="awaiting_create"
const val unknown="generation_submission_unknown"
const val url="https://www.seaart.ai/ja/create/image"
val logout=N("ログアウト")
fun page(vararg content:N?, address:String=url, focused:Boolean=false)=N(kids=listOf(
    N(address,viewIdResourceName="com.android.chrome:id/url_bar",isFocused=focused),
    N(className="android.webkit.WebView",kids=content.toList())))
suspend fun main() {
    var failures=0
    suspend fun test(name:String,root:N?, expected:String=wait, initial:String=wait,
                     saved:String=editor, inputs:Int=0, others:Int=0, launches:Int=0,
                     run:suspend ChromeAssistService.()->Unit={ SeaArtAndroidFlow(this).advance() }) {
        Count.reset()
        val c=ChromeAssistService()
        c.proof={ true } // Original normal fixtures assume independent owner evidence.
        c.data.putAll(mapOf(state to initial,resume to saved,since to System.now.toString(),
            "seaartResumeSince" to System.now.toString(),"seaartPendingId" to "job","seaartPendingPrompt" to "fictional landscape prompt"))
        c.rootInActiveWindow=root
        c.run()
        with(Count) {
            val ok=c.data[state]==expected && read+click==0 && other==others && input==inputs && launch==launches &&
                c.data[resume]==(if(expected==wait) saved else "")
            if(!ok) failures++
            println("$name ${c.data[state]} / ${c.data[resume]} getters=$read clicks=$click inputs=$input other=$other generate=$generate launch=$launch ok=$ok")
        }
    }
    test("logout",page(logout),editor)
    test("signOut",page(N("Sign out")),editor)
    test("profile",page(N("プロフィール")))
    test("brand",N("SeaArt",kids=listOf(logout)))
    for(a in listOf("https://else.invalid/seaart.ai","https://seaart.ai.fake.invalid/",
        "https://seaart.ai@else.invalid/","seaart.ai…","https://else.invalid/?next=https://seaart.ai/"))
        test("foreign",page(N("SeaArt"),logout,address=a))
    test("focused",page(logout,focused=true))
    test("password",page(N(forbidden=true,isPassword=true),logout))
    test("input",page(N(forbidden=true,isEditable=true),logout))
    test("hidden",page(N(forbidden=true,isVisibleToUser=false,kids=listOf(N(forbidden=true),logout))))
    for(m in listOf("ログイン","Sign in","Googleでログイン","OTP","CAPTCHA","認証エラー","再認証"))
        test(m,page(logout,N(m)))
    test("null",null)
    test("missing",page(logout,null))
    test("limit",page(logout,*Array(2500){N()},N("OTP")))
    test("deep",page(logout,(1..42).fold(N("OTP")){n,_->N(kids=listOf(n))}))
    test("blank",page(logout),saved="")
    test("invalid",page(logout),saved="bogus")
    test("paid",page(logout),saved="awaiting_generate")
    test("stopUnknown",null,unknown,unknown,"") { actions[1]() }
    test("startUnknown",null,unknown,unknown,"") { actions[0]() }
    test("fresh",null,create,"","awaiting_generate",launches=1) { actions[0]() }
    test("event",page(logout),editor) { event(); queue.lastOrNull()?.invoke() }
    test("late",page(logout),"") { event(); actions[1](); queue.lastOrNull()?.invoke() }
    test("timeout",null,"") { System.now+=900001; SeaArtAndroidFlow(this).advance() }
    test("timeoutPaid",null,"generation_result_unknown",saved="awaiting_download") {
        System.now+=900001; SeaArtAndroidFlow(this).advance()
    }
    val field=N(isEditable=true,isFocused=true,hintText="Prompt")
    test("editor",page(field),"awaiting_prompt_confirmation",editor,"",inputs=1,others=1) {
        SeaArtAndroidFlow(this).advance()
    }
    test("switch",page(logout),editor) {
        SeaArtAndroidFlow(this).advance()
        rootInActiveWindow=page(N("SeaArt"),field,address="https://else.invalid/")
        SeaArtAndroidFlow(this).advance()
    }
    test("markerSearch",N(kids=listOf(N(forbidden=true,isPassword=true),
        N(forbidden=true,isVisibleToUser=false,kids=listOf(N(forbidden=true))),N("SeaArt"),logout)))
    test("foreignPackage",N("SeaArt",packageName="other",kids=listOf(logout)))
    test("mixedWindow",page(N("ログアウト",windowId=2)))
    test("otherPage",page(logout,address="https://www.seaart.ai/ja/community"))
    test("stale",page(logout)) { data["seaartResumeSince"]="1"; SeaArtAndroidFlow(this).advance() }
    test("expiredUnknown",page(logout),unknown,unknown,"") {
        System.now+=900001; SeaArtAndroidFlow(this).advance()
    }
    test("savedUnknown",page(logout),saved=unknown)
    test("expireSavedUnknown",null,unknown,saved=unknown) {
        System.now+=900001; SeaArtAndroidFlow(this).advance()
    }
    test("boundary",page(logout),editor) {
        System.now+=900000; SeaArtAndroidFlow(this).advance()
    }
    test("pollExpired",null,"generation_result_unknown",saved="awaiting_download_detail") {
        System.now+=899999; event(); queue.firstOrNull()?.invoke()
    }
    test("stopPaid",null,"generation_result_unknown",saved="awaiting_download") { actions[1]() }
    test("download",page(logout),"awaiting_download",saved="awaiting_download")
    test("again",page(N("Googleでログイン")),wait,editor,editor) {
        val flow=SeaArtAndroidFlow(this)
        flow.advance()
        rootInActiveWindow=page(logout); flow.advance()
        rootInActiveWindow=page(N("OTP"),logout,field); flow.advance()
    }
    test("normalHome",page(N("Log out"),address="seaart.ai/ja/"),create,saved=create)
    test("authInput",page(N(forbidden=true,isEditable=true),N("OTP")),wait,editor,editor)
    val generate=page(N("SeaArt"),N("生成する"),N("生成結果"))
    test("paidReplay",page(logout),saved="awaiting_generate") {
        val flow=SeaArtAndroidFlow(this)
        flow.advance(); rootInActiveWindow=generate; flow.advance()
    }
    test("unknownReplay",generate,unknown,unknown,"") { repeat(2) { SeaArtAndroidFlow(this).advance() } }
    test("lateJob",page(field),editor,editor,"") {
        event(); tick={ data[since]=System.now.toString() }; queue.last().invoke()
    }
    test("fakeAddress",N(kids=listOf(N(className="android.webkit.WebView",kids=listOf(
        N(url,viewIdResourceName="com.android.chrome:id/url_bar"),logout)))))
    test("cut",page(logout,address="seaart.ai"))
    test("oldDownload",null,"generation_result_unknown","awaiting_download","") {
        System.now+=900001; SeaArtAndroidFlow(this).advance()
    }
    test("authEditor",page(N("ログイン"),N(forbidden=true,isEditable=true,hintText="Prompt")),wait,editor,editor)
    test("secondSite",page(logout),editor) {
        SeaArtAndroidFlow(this).advance()
        rootInActiveWindow=page(N("SeaArt"),field,address="https://seaart.ai/ja/community")
        SeaArtAndroidFlow(this).advance()
    }
    test("promptConfirmed",page(N("fictional landscape prompt",isEditable=true,hintText="プロンプト")),
        "awaiting_generate","awaiting_prompt_confirmation","")
    test("passwordPause",page(N(forbidden=true,isPassword=true)),wait,editor,editor)
    test("realCycle",page(N("Googleでログイン")),editor,editor,"") {
        val flow=SeaArtAndroidFlow(this)
        val before=data[since]
        flow.advance()
        check(data[state]==wait && data[resume]==editor)
        rootInActiveWindow=page(logout)
        event(); queue.lastOrNull()?.invoke()
        check(data[since]==before)
    }
    println("failures=$failures")
    check(failures==0)
}
