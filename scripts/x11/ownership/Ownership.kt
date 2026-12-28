package com.zeroagent.app

import android.view.accessibility.AccessibilityNodeInfo as Node
import kotlinx.coroutines.runBlocking
import org.json.JSONArray

private fun wrapper(name:String, vararg children:Node) = Node(name, children=children)
private fun missing(name:String="tweet") = wrapper(prefix+name, image())
private fun second() = image(40, url+"b")

fun main(args:Array<String>) = runBlocking {
    var errors=0
    suspend fun test(kind:String, name:String, node:Node, expect:String="", protected:List<Node> = emptyList()) {
        val root=wrapper("",Node(prefix+"search_results_header","Search results for test"),node)
        val posts=XAccessibilityCollector.collectVerified(root)
        val observed=frame(root)
        val direct=XImageAssociationGuard.associate(observed,observed,100,100)
        val s=ChromeAssistService(name,root)
        try {
        s.runPage()
        val rows=JSONArray(s.data)
        val owners=(0 until rows.length()).joinToString(",") { rows.getJSONObject(it).getString("postId") }
        val ids=s.verifiedRows().joinToString(","){it.id}
        if(name=="sibling" && rows.length()==1)
            check(rows.getJSONObject(0).getString("mediaHash")==XImageAssociationGuard.mediaHash(url+"b"))
        if(name=="slots32") check(observed?.anchors?.size==32)
        if(name in listOf("slots33","deep25","node901","null")) check(observed==null)
        val reads=protected.sumOf { it.reads }
        val resolver=s.contentResolver
        println("$kind $name want=[$expect] owner=[$owners] verified=${posts.size} slots=${observed?.anchors?.size} direct=${direct.size} posts=[$ids] update=${s.updated} capture=${s.captures} insert=${resolver.inserts} stream=${resolver.streams} delete=${resolver.deletes} put=${s.writes} reads=$reads pixel=${resolver.pixel}")
        if(owners!=expect || reads!=0 || s.updated!=0 || resolver.deletes!=0) errors++
        if(kind=="normal" && (posts.size!=s.verifiedRows().size || s.captures!=1 || resolver.streams!=1)) errors++
        if(kind=="reject" && direct.isNotEmpty()) errors++
        } finally { s.filesDir.deleteRecursively() }
    }
    for(id in listOf("tweet","tweet_card","tweet_container","tweet_root")) {
        test("reject",id,card(missing(id)))
        test("normal","own-$id",card(image()).apply { viewIdResourceName=prefix+id },"12345")
    }
    for(id in listOf("quoted_post","embedded","reply","profile","article","future_card","tweet_fake","tweet_card_extra"))
        test("reject",id,card(missing(id)))
    test("reject","articleLayout",card(wrapper(prefix+"layout",image()).apply { className="article" }))
    test("reject","clickableLayout",card(wrapper(prefix+"layout",image()).apply { isClickable=true }))
    test("reject","articleRole",card(wrapper("",image()).apply { className="article" }))
    test("reject","foreignId",card(wrapper("other:id/tweet",image())))
    test("reject","anonymous",card(wrapper("",image())))
    test("reject","missingURL",card(missing().apply { body="body";label="2 likes" }))
    test("reject","missingBody",card(card(image(),body="")))
    test("reject","fakeStatus",card(missing().apply { body="body"; label="https://x.com.fake/a/status/67890\n2 likes" }))
    test("reject","foreignArticle",card(card(image(),id="67890").apply { viewIdResourceName=prefix+"article" }))
    test("reject","deep",card(wrapper(prefix+"layout",missing())))
    test("reject","reverseDeep",card(wrapper(prefix+"tweet",wrapper(prefix+"layout",image()))))
    test("reject","labelledLayout",card(wrapper(prefix+"layout",image()).apply { body="other" }))
    test("reject","profileImage",card(image().apply { viewIdResourceName=prefix+"profile_image" }))
    test("reject","pretendImage",card(image().apply { className="NotAnImageCard" }))
    test("reject","sameHash",card(image(40),missing()))
    test("reject","sameHashVerified",card(image(40),card(image(),id="67890")))
    test("reject","overlap",card(image(11,url+"b"),missing()))
    test("reject","sameIdConflict",card(card(image(),author="b")))
    test("reject","noParentURL",card(image()).apply { label="2 likes" })
    test("normal","androidImage",card(image().apply { className="android.widget.ImageView" }),"12345")
    test("normal","direct",card(image()),"12345")
    test("normal","layout",card(wrapper(prefix+"layout",image())),"12345")
    test("normal","multi",card(image(),second()),"12345,12345")
    test("normal","alias",card(image(label="$url.jpg?name=small\n$url?format=png")),"12345")
    test("normal","likes",card(image()),"12345")
    test("mixed","sibling",card(missing(),second()),"12345")
    test("normal","knownChild",card(card(image(),id="67890"),second()),"67890,12345")
    test("normal","ownInside",card(wrapper(prefix+"embedded",card(image(),id="67890"))),"67890")
    test("normal","parallelPosts",wrapper("",card(image()),card(second(),id="67890")),"12345,67890")
    test("normal","sameRecord",card(card(image())),"12345")
    test("normal","slow",card(image()),"12345")
    for(mode in listOf("heading","stop","rotation")) test("time",mode,card(image()))
    test("time","lateChild",card(wrapper(prefix+"layout",image())))
    for(mode in listOf("aba","pixels")) test("limit",mode,card(image()),"12345")
    val field=Node().apply { isEditable=true; isFocused=true }
    test("privacy","focused",card(field,image()),protected=listOf(field))
    for(mode in listOf("hidden","password","editable","credential","package","window")) {
        val child=card(image(),id="67890")
        when(mode){
            "hidden" -> child.isVisibleToUser=false
            "password" -> child.isPassword=true
            "editable" -> child.isEditable=true
            "credential" -> child.viewIdResourceName=prefix+"login_password"
            "package" -> child.packageName="other"
            "window" -> child.windowId=9
        }
        test("privacy",mode,card(child),protected=listOf(child,child.children[0]!!))
    }
    for(n in listOf(32,33)) test("budget","slots$n",card(*Array(n){missing().apply {
        children[0]!!.label=url+it
    }}))
    test("budget","deep25",card((1..24).fold(image()){n,_->wrapper(prefix+"layout",n)}))
    test("budget","node901",card(image(),*Array(897){Node()}))
    test("budget","null",card(image(),null))
    if(args.isEmpty()) {
        val corrupt = ChromeAssistService("corruptStore",wrapper("",Node(prefix+"search_results_header","Search results for test"),card(image())))
        try {
            if(corrupt.integratedStorage) {
                test("reject","mixedUrlOnImage",card(image(label="$url\nhttp://x.com/b/status/67890")))
                test("mixed","mixedUrlNested",card(card(image(),id="67890").apply {
                    label += "\nhttp://x.com/c/status/98765"
                },second()),"12345")
                val file = java.io.File(corrupt.filesDir,"popular_x_posts.json")
                val invalid = "[broken"
                file.writeText(invalid)
                corrupt.runPage()
                check(file.readText()==invalid && corrupt.text.contains("投稿記録"))
            }
        } finally { corrupt.filesDir.deleteRecursively() }
        check(errors==0)
    }
}
