package com.zeroagent.app
import android.view.accessibility.AccessibilityNodeInfo as Node
import com.zeroagent.app.XImageAssociationGuard as Guard

// Unused dependencies of the legacy collect() path only.
object PopularPostMemory { class Post(val id:String,val url:String,val author:String,val body:String,val likes:Long) }
object XPostExtractor { fun parseLikes(value:String):Long?=error(value) }

const val prefix="com.twitter.android:id/"
const val url="https://pbs.twimg.com/media/Example_123"
fun image(x:Int=10,label:String=url)=Node(label=label,className="ImageView",x=x)
fun card(vararg children:Node?,id:String="12345",author:String="a",body:String="body",likes:Int=2)=
    Node(prefix+"tweet",body,"https://x.com/$author/status/$id\n$likes likes",children=children)
internal fun frame(root:Node)=XAccessibilityCollector.collectImageAnchors(root)?.let {
    Guard.Frame(1,0,Guard.Box(0,0,100,100),it)
}
fun main(args:Array<String>){
    var fp=0
    var fn=0
    fun test(name:String,root:Node,expected:String="",group:String="core"){
        val got=Guard.associate(frame(root),frame(root),100,100).joinToString(","){it.postId}
        println("$group $name expected=[$expected] actual=[$got]")
        if(group=="interaction" && args.isEmpty()) check(expected==got)
        if(group=="core" && expected!=got){
            if(expected.isEmpty()) fp++ else fn++
        }
    }
    test("pending288",card(card(image(),body="")),group="overlap")
    test("pending288NoLabel",card(Node(prefix+"tweet",children=arrayOf(image()))),group="overlap")
    test("author",card(card(image(),author="b")))
    test("body",card(card(image(),body="other")))
    test("likes",card(card(image(),likes=3)))
    test("package",card(image().apply { packageName="other" }))
    test("window",card(Node(children=arrayOf(image())).apply { windowId=2 }))
    test("quote",card(Node(prefix+"quoted_post",children=arrayOf(image()))))
    test("quoteLabel",card(Node(label="引用ポスト",children=arrayOf(image()))))
    test("unknownStatus",card(Node(prefix+"future","other","https://x.com/b/status/67890",children=arrayOf(image()))))
    for((i,bad) in listOf("http://pbs.twimg.com/media/Another_123","https://evil.example/media/Another_123",
        "https://pbs.twimg.com/media/%zz","https://pbs.twimg.com.evil/media/Another_123").withIndex())
        test("mixed$i",card(image(label="$url\n$bad")))
    test("mixedText",card(image().apply { body="https://pbs.twimg.com/media/Another_123" }))
    test("parent",card(image()),"12345")
    test("wrapper",card(Node(prefix+"layout",children=arrayOf(image()))),"12345")
    test("caption",card(image(label="説明\n$url").apply { body="写真" }),"12345")
    test("nonImage",card(Node(body="http://bad/media/x"),image()),"12345")
    test("alias",card(image(label="$url.jpg?name=small\n$url?format=png")),"12345")
    fun other()=image(40,url+"b")
    val mixed="$url\nhttp://pbs.twimg.com/media/Another_123"
    test("duplicateVeto",card(image(label=mixed),image(40)),group="interaction")
    test("overlapVeto",card(image(label=mixed),image(11,url+"b")),group="interaction")
    test("quoteCollision",card(Node(prefix+"quoted_post",children=arrayOf(image())),image(40)),group="interaction")
    test("multi",card(image(),other()),"12345,12345")
    test("nested",card(card(image(),id="67890"),other()),"67890,12345")
    test("neighbor",Node(children=arrayOf(card(image()),card(other(),id="67890"))),"12345,67890")
    test("independent",Node(children=arrayOf(card(card(image(),author="b")),card(other(),id="67890"))),"67890","interaction")
    for(n in listOf(image().apply { isEditable=true },image().apply { isPassword=true },image().apply { isVisibleToUser=false })){
        check(frame(card(n))!!.anchors.isEmpty() && n.reads==0 && n.released==1)
    }
    check(frame(card(null))==null)
    check(frame(card(*Array(900){Node()}))==null)
    check(frame((1..25).fold(image()){n,_->Node(children=arrayOf(n))})==null)
    val bad=image().apply { fail=true }
    val root=card(bad)
    check(runCatching { frame(root) }.isFailure && bad.released==1 && root.released==0)
    val steady=frame(card(other()))
    val changed=frame(card(image(label=mixed),other()))
    check(Guard.associate(steady,changed,100,100).isEmpty())
    val a=frame(card(image()))
    val b=frame(card(other()))
    check(Guard.associate(a,b,100,100).isEmpty())
    check(Guard.associate(a,frame(card(image())),100,100).size==1)
    println("privacy/release/null/limits/exception/change OK; ABA endpoints accepted")
    println("falseAccept=$fp falseReject=$fn")
    if(args.isEmpty()) check(fp+fn==0)
    review(args.isNotEmpty())
}
