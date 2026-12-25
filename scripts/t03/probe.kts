    // Insert inside the pinned Journey main in a disposable tree only.
    println("original selections=$selections state=${state()}")
    for (kind in listOf("early", "same", "missing", "old", "one", "five", "foreign")) {
        val n = when (kind) {
            "old" -> 0
            "one" -> 1
            "five" -> 5
            else -> 4
        }
        val extra = List(n) { "https://seaart.ai/demo/probe_${kind}_$it.png" }
        val shown = grid + extra
        val clicks = selections
        val sent = attempts
        val count = downloads.size
        val ticks = advances
        val initial = Clock.now
        val index = store.list().length()
        begin()
        screen(grid)
        screen(if (kind in listOf("early", "missing")) shown else grid)
        screen(if (kind in listOf("early", "same", "missing")) shown else grid,
            if (kind == "missing") "" else "Generating")
        screen(shown)
        val phase = state()
        val target = extra.firstOrNull() ?: old
        if (selections > clicks) check(selected == target)
        // Identical synthetic detail and file even on a blocked branch.
        selected = target
        screen(shown, detail = true)
        file(target.substringAfterLast('/'), target, Clock.now + 1)
        Clock.now += 2
        val status = SeaArtDownloadImporter.scan(service).status
        val paths = store.list().getJSONObject(index).optJSONArray("image_paths")
        val added = paths?.length() ?: 0
        if (added == 1) {
            check(File(paths!!.getString(0)).readText() == target)
            check(File(dir, prefs.get("seaartPostCopyName")).readText() == target)
        }
        check(attempts == sent + 1)
        println("$kind ms=${Clock.now-initial} flow=${advances-ticks} phase=$phase detail=${selections-clicks} dl=${downloads.size-count} scan=$status saved=$added")
    }
