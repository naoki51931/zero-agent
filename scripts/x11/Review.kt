package com.zeroagent.app

import com.zeroagent.app.XImageAssociationGuard as Guard

internal fun review(baseline: Boolean) {
    var negative = 0
    var positive = 0
    var accepted = 0
    var rejected = 0
    fun count(a: Guard.Frame?, b: Guard.Frame?) = Guard.associate(a, b, 100, 100).size
    fun test(name: String, expected: Int, a: Guard.Frame?, b: Guard.Frame? = a) {
        val actual = count(a, b)
        println("review $name expected=$expected actual=$actual")
        if (expected == 0) negative++ else positive++
        if (actual > expected) accepted++
        if (actual < expected) rejected++
    }
    fun single(author: String = "a", body: String = "body", likes: Int = 2) =
        frame(card(image(), author = author, body = body, likes = likes))
    val a = single()
    fun change(name: String, left: Guard.Frame?, right: Guard.Frame?) {
        check(count(left, left) == 1 && count(right, right) == 1)
        test("$name-forward", 0, left, right)
        test("$name-reverse", 0, right, left)
    }
    change("author", a, single(author = "b"))
    change("content", a, single(body = "other"))
    change("url-content", a, single("b", "other"))
    check("Aa".hashCode() == "BB".hashCode())
    change("equal-hashCode", single(body = "Aa"), single(body = "BB"))
    test("same", 1, a, single())
    test("likes", 1, a, single(likes = 3))
    test("alias", 1, a, frame(card(image(label = "$url.jpg?name=small\n$url?format=png")).apply {
        label = "https://www.twitter.com/A/status/12345?s=20\n2 likes"
    }))

    val pair = "$url\n${url}b"
    fun peer(x: Int = 40) = image(x, url + "c")
    fun mixed(label: String = pair) = frame(card(image(label = label), peer()))
    test("first", 0, frame(card(image(label = pair), image(40))))
    test("second", 0, frame(card(image(label = pair), image(40, url + "b"))))
    test("overlap", 0, frame(card(image(label = pair), peer(12))))
    test("marker", 0, frame(card(image(label = "$pair\nhttp://pbs.twimg.com/media/Bad_1234"), image(40))))
    test("text-conflict", 0, frame(card(image().apply { body = url + "b" }, image(40, url + "b"))))
    val steady = frame(card(peer()))
    test("added", 0, steady, mixed())
    test("removed", 0, mixed(), steady)
    test("replaced", 0, mixed(), mixed("$url\n${url}d"))
    test("unrelated", 1, mixed())
    test("separate", 2, frame(card(image(), peer())))
    test("repeated-alias", 1, frame(card(image(label = "$url\n$url.webp?name=orig"))))
    fun many(n: Int) = mixed((1..n).joinToString("\n") { "$url$it" })
    val limit = many(31)
    val overflow = many(32)
    val large = many(4096)
    test("limit32", 1, limit)
    test("limit33", 0, overflow)
    test("large", 0, large)
    println("review slots=${limit?.anchors?.size} overflowNull=${overflow == null} largeNull=${large == null}")
    check(frame(card(image(label = pair).apply { windowId = 2 }, peer())) == null)
    check(frame(card(image(label = pair).apply { packageName = "other" }, peer())) == null)
    println("review falseAccept=$accepted/$negative falseReject=$rejected/$positive")
    if (!baseline) {
        check(accepted + rejected == 0)
        check(limit?.anchors?.size == 32 && overflow == null && large == null)
        check(mixed()!!.anchors.map { it.ownerVerified } == listOf(false, false, true))
    }
}
