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
