# X11 投稿と画像の所属

基準 e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c（main Build 50315069409、Smoke 50315069436 成功）。#101 統合済。#283 監査の専用証拠を補う。#288 76b8817 は差分参照のみ。

## 経路と判定

ChromeAssistService.xImageFrame は結果画面と root を確認し、collectImageAnchors と window・rotation・viewport を合わせる。captureResearchEvidence は撮影前後を associate に渡す。矛盾する Record は同一走査内で deduplicate し、著者・本文・いいね数のどれが異なってもその ID を除外する。別 package/window は走査不完全扱いでフレーム全体を使わない。引用を示す resource・単独ラベル・status 行は否定材料に限る。画像の text も混在の拒否にのみ使う。疑義のある候補もフレーム比較と領域衝突判定に残す。

結果画面の再確認後、XLocalImageAssociations.record は URI・投稿 ID・mediaHash をキーに座標を記録する。所属の再照合はない。保存処理・スクショ・AI 経路の変更なし。書込試験なし。

## ローカル JVM

Kotlin 2.1.20、JDK 21。bash scripts/x11/run.sh で実 collector・Record・guard を合成 Node/Rect とコンパイルする。旧版は基準の git archive に同じ scripts/x11 をコピーして末尾に baseline を付ける。表は各ケースの最終採用 ID（出現順）。core の負例 13 件と正常 8 件をケース単位で別集計。interaction と overlap は集計外。JUnitCore の XImageAssociationGuardTest は旧 6/6、新 7/7。これらは Actions ステップの集計値とは別。

|区分|ケース|期待|旧|新|
|---|---|---|---|---|
|overlap|pending288|[]|[12345]|[]|
|overlap|pending288NoLabel|[]|[12345]|[12345]|
|core|author|[]|[12345]|[]|
|core|body|[]|[12345]|[]|
|core|likes|[]|[12345]|[]|
|core|package|[]|[12345]|[]|
|core|window|[]|[12345]|[]|
|core|quote|[]|[12345]|[]|
|core|quoteLabel|[]|[12345]|[]|
|core|unknownStatus|[]|[12345]|[]|
|core|mixed0|[]|[12345]|[]|
|core|mixed1|[]|[12345]|[]|
|core|mixed2|[]|[12345]|[]|
|core|mixed3|[]|[12345]|[]|
|core|mixedText|[]|[12345]|[]|
|core|parent|[12345]|[12345]|[12345]|
|core|wrapper|[12345]|[12345]|[12345]|
|core|caption|[12345]|[12345]|[12345]|
|core|nonImage|[12345]|[12345]|[12345]|
|core|alias|[12345]|[12345]|[12345]|
|interaction|duplicateVeto|[]|[]|[]|
|interaction|overlapVeto|[]|[]|[]|
|interaction|quoteCollision|[]|[]|[]|
|core|multi|[12345,12345]|[12345,12345]|[12345,12345]|
|core|nested|[67890,12345]|[67890,12345]|[67890,12345]|
|core|neighbor|[12345,67890]|[12345,67890]|[12345,67890]|
|interaction|independent|[67890]|[12345,67890]|[67890]|

#288 が担う isCard による親 ID 解除は実装していない。本文欠落でも status 行がある例は独立の引用判定でも止まる。手掛かりのない既知子カードは親に誤採用のまま。未知名だけでは通常ラッパーと引用を区別できない。引用ラベルや URL の表記差による見逃し・過剰拒否もあり得る。

旧新とも不可視・password・editable の内容アクセス 0、子解放各 1、例外時も子 1・借用 root 0。null 子・901 ノード・深さ 25 は null。例外は合成 getter から伝播。サービス側 root は finally をコード確認のみ。異なる末端観測 A→B は 0、間に B を観測しても A→A の比較は 1。枠と URL が同じまま画素だけ変わる場合、別世代の root、保存待ち中の入れ替わりは入力で区別できない。実機や画素の検証なし。

## #289 追加レビュー（旧版 20fe5a7f88ceb5252cc6587c47f8c1aa6da8d9c8）

main e7eb819 のまま、他 PR の取込なし。上記の比較とは別集計。旧版の app に今回の scripts/x11 を組み合わせて bash scripts/x11/run.sh baseline、新版は bash scripts/x11/run.sh。合成 Android 型から実関数に渡し、表は associate の採用件数を示す。追加の誤採用 18/18 → 0/18、誤拒否 0/7 → 0/7。所属変更 4 組は旧新とも各端点単独で 1 件採用を確認し、順方向と逆方向を各 1 ケースとした。equal-hashCode は異なる本文の String.hashCode が一致する例。

|ケース|期待|旧|新|
|---|---:|---:|---:|
|author-forward|0|1|0|
|author-reverse|0|1|0|
|content-forward|0|1|0|
|content-reverse|0|1|0|
|url-content-forward|0|1|0|
|url-content-reverse|0|1|0|
|equal-hashCode-forward|0|1|0|
|equal-hashCode-reverse|0|1|0|
|same|1|1|1|
|likes|1|1|1|
|alias|1|1|1|
|first|0|1|0|
|second|0|1|0|
|overlap|0|1|0|
|marker|0|1|0|
|text-conflict|0|1|0|
|added|0|1|0|
|removed|0|1|0|
|replaced|0|1|0|
|unrelated|1|1|1|
|separate|2|2|2|
|repeated-alias|1|1|1|
|limit32|1|1|1|
|limit33|0|1|0|
|large|0|1|0|

正規 URL（著者・ID）と本文の SHA-256 をメモリ内で比較し、返却前に除去する。単一観測の deduplicate は不変。いいね数は前後比較に含めない。複数 hash は同一画像内で別名をまとめ、未確認として全件残す。画像 text 単独から採用しない。31 種と別画像 1 件で枠数 1→32、32 種または 4096 種と別画像の組合せは旧版で通り、新版は null。別 package/window は両版 null。

既存 core の誤採用 0/13、誤拒否 0/8、interaction 4/4、不可視・入力・解放・null・上限・例外の検査は旧新で一致。#288 未取込の pending288NoLabel は両版 1 件誤採用。ローカル JUnitCore は 7/7 → 8/8（比較用証拠の一致と除去を追加）。Actions のステップとは別の実測。

追加の一時メモリ試験では現行 record と模擬 Context・LocalSettings を使用。保存項目は従来の 8 キーのみ。遅延で別投稿に変わっても古い所属 1 件を記録。A→B→A の両端も 1 件採用。画素だけの変化や真の root 世代は観測できず、実機での一致は保証しない。
