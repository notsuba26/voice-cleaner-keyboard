# Phase 2 調査報告（Voice Cleaner 拡張を Sumire フォークに入れる）

基点: `notsuba26/phase1-base` 80e6408。コードは変更していない（調べただけ）。
パスは断りのない限り、このリポジトリの `app/src/main/java/com/kazumaproject/markdownhelperkeyboard/` からの相対（以下 `P/`）。`IMEService.kt` は `P/ime_service/IMEService.kt`（40267行）。
比較側の voice-cleaner-app は `git show` で読むだけ。server.js は `origin/main`、android-ime は `origin/notsuba26/t104-android-step2`（`android/app/src/main/java/dev/notsuba26/voicecleaner/`、以下 `VC/`）。step1 は step2 の部分集合（FloatingLogic・AccessibilityService が無いだけ）なので step2 で読んだ。

## 結論の一覧

1. ツールバーは `ShortcutType` enum ＋ `ShortcutAdapter`（RecyclerView）で、ボタン追加は enum 末尾に足して `when` に 1 枝足すだけ。本家との衝突が最小。
2. 選択範囲／全体は `currentInputConnection` 経由。Sumire に「選択を置換」の既存の型（Gemma 用）があり、それに倣うのが安全。android-ime の全体置換は窓付き入力欄（Keep 等）で壊れるので、そのままでは使えない。
3. android-ime はサーバー通信・差分抽出・ガード類は**ほぼそのまま**持ち込める。IME 本体と修正ダイアログは**書き直し**。
4. Sumire にはすでに音声入力があり、途中経過（onPartialResults）を入力欄の下線付き文字（composing）に出す仕組みも**実装済み**。新規に作る必要はない。
5. kzkhykw のリンクは**確かめられなかった**（X は 402 で読めない）。フォーク元の候補としては、GitHub 上に同名アカウントがあるが、キーボード系リポジトリは見当たらない。
6. 辞書同期は「**片方向（Voice Cleaner → Sumire）の取り込みならできる**」。両方向は難しい（読みの食い違い・Sumire に外部公開の口が無い）。
7. Sumire は MIT。著作権表示とライセンス文の同梱を守ればフォーク・改変・再配布できる。辞書データは別条件。

---

## 1. 上部ツールバー（候補バーまわり）

**結論**: 上部の「候補バー」と「ショートカットツールバー」は別物。ボタンを足す対象は後者で、`ShortcutType` に値を足すのが最も衝突しにくい。

- レイアウト: `app/src/main/res/layout/main_layout.xml`
  - 候補一覧の入れ物 `suggestionView_parent`（ConstraintLayout、約 79 行付近）。その中に音声バー用 `voice_input_bar_container`（87 行）、`suggestion_recycler_view`、`suggestion_visibility`。
  - ツールバー本体は `shortcut_toolbar_recyclerview`（140–143 行、高さ 36dp の RecyclerView）。
- ボタンの定義: `P/short_cut/ShortcutType.kt`（enum、1–151 行）。各値は `id` / アイコン / 説明を持つ。`VOICE_INPUT` は 113–117 行。`fromId(id)`（149 行）で保存済みの id から復元。
- 表示アダプタ: `P/ime_service/adapters/ShortcutAdapter.kt`（`ListAdapter<ShortcutType, …>`、`onItemClicked` を持つ、26–36 行）。
- IMEService 側の接続:
  - 生成 `shortcutAdapter = ShortcutAdapter()` 4657 行
  - 表示リスト更新 `refreshShortcutAvailability()` 30236–30252 行（`configuredShortcutItems` を `filter` して `submitList`。GEMMA_HANDWRITING のように条件で隠す前例あり）
  - クリック処理 `handleShortcutAction(type, mainView)` 30921 行〜（`when (type)` が enum の全値を網羅。`VOICE_INPUT` は 30994 行、`SELECT_ALL` 30976 行、`COPY` 30980 行）
- 並び・オン/オフの保存: `P/repository/ShortcutRepository.kt`（Room、`initDefaultShortcutsIfNeeded` 80–87 行、`getAllShortcutsWithStatus` 93 行〜）。設定画面 `short_cut/ui/ShortcutAddBottomSheetFragment.kt:163`、`ShortcutSettingViewModel.kt:101` は `ShortcutType.entries` から自動で一覧を作る。

**差し込み方（候補）**
- 案A（推奨度高）: `ShortcutType` の**末尾に** `VC_POLISH_SELECTION` / `VC_POLISH_ALL` / `VC_UNDO` / `VC_CORRECT`（名前は仮）を足し、`handleShortcutAction` の `when` に枝を足す（`when` が網羅式なので足し忘れはコンパイルで分かる）。設定画面の追加シートにも自動で出る。変更箇所は enum・`when`・アイコン drawable・文字列の 4 点で、本家更新で衝突しやすい IMEService 本体への追加は枝の中身を別クラスに逃がせば数行で済む。
- 注意: 既存ユーザーはツールバーの並びが DB に保存済みなので、新ボタンは**自動では出ない**（`initDefaultShortcutsIfNeeded` は空のときだけ初期化）。フォークの初回に出したいなら、デフォルト一覧 `defaultShortcuts` に足すか、起動時に一度だけ追加する処理が要る。
- 案B: `main_layout.xml` にボタンを直接足す。見た目は自由だが、本家のレイアウト更新と衝突しやすい。非推奨。
- 配置の別案: `voice_input_bar_container`（87 行）を使うと音声入力中の帯に出せる（4 参照）。
- 本家衝突回避の一般方針: 新規ロジックは新パッケージ（例 `P/voicecleaner/`）に置き、`IMEService.kt` には呼び出し 1 行だけ足す。`IMEService.kt` は 4 万行で本家が頻繁に触るため。AGENTS.md の不変条件（後述 2）と、編集後に回す契約テストの対象でもある。

## 2. 選択範囲・入力欄の文の読み書き

**結論**: `currentInputConnection` を直接使う。選択の置換には既存の型があり、窓付き `ExtractedText` を扱う規則（AGENTS.md §1-3）が決まっている。

- 選択文字の取得: `inputConnection.getSelectedText(0)`（`IMEService.kt:17709`、`:36753`、`:1435`）。選択状態は `editorTextSelected` / `selectedEditorText`（`:1404–1441`、`:21936–21937`）で追跡。
- 選択の置換（Gemma の「選択範囲にプロンプト」）: `executeSelectionAction`（17650–17690 行）→ 結果を `replaceSelectedTextWithActionResult`（17696–17746 行）。この関数が重要で、
  - 世代確認: `editorMutationRevision` と `horizontalCursorSelectionRevision`、現在の選択文が元文と一致するか、preedit が空かを確認してから書く（17707–17725 行）
  - 書き込み: `beginBatchEdit(); commitText(transformedText, 1); endBatchEdit()`（17731–17736 行）
  - 取り消し履歴: `pushEditHistoryEntry(EditHistoryEntry.ReplaceCommittedText(beforeText, afterText))`（17738 行、定義 3682 行、undo 側 33457 / 33528 行）→「元に戻す」ボタンは**この既存の履歴をそのまま使える可能性が高い**
  - 要求の世代: `selectionActionRequestId`（`isSelectionActionRequestCurrent` 17760 行）。AGENTS.md §1-5 の「非同期は世代トークンで検証」に合致。
- 全体選択: `selectAllText()`（22739–22757 行）。`performContextMenuAction(selectAll)` を先に試し、だめなら `getExtractedText` から `setSelection(0, baseOffset + textLen)`。窓付きエディタへの配慮（`startOffset < 0`、`partialStartOffset` の判定）が入っている。
- 全体の文を読む: Sumire に「入力欄全体を文字列で返す」関数は見当たらない。`getExtractedText(ExtractedTextRequest(), 0)` は使われている（22750、36735 行）。
- 守る規則（AGENTS.md §1）:
  - `inputString` / `stringInTail` は `preeditState.*` 経由でのみ更新。composing を `setComposingText("",0)` で消さない。
  - 窓付き ExtractedText（Google Keep 等）では `extracted.selectionStart/End` をそのまま `setSelection` に渡さない。`startOffset` を足し、`partialStartOffset` を確認する。
  - 変更後は `PreeditStateOrderingContractTest` など 3 テストを毎回実行（AGENTS.md の指定コマンド）。

**整えた結果を戻す方法（候補）**
- 選択: 17696–17746 行と同じ手順（検証 → `beginBatchEdit` → `commitText(結果,1)` → `pushEditHistoryEntry`）。
- 全体: 「`selectAllText()` 相当で全選択 → 同じ置換」が既存部品の組み合わせで済む。`setSelection(0, text.length)` を直に呼ぶ方式は 3 の理由で避ける。
- 変換待ちの間に入力欄が変わったら**書かない**（Sumire は元文との一致確認で担保。android-ime の `GenerationTracker` と同じ考え方）。
- 未確認: 実機の各アプリ（Chrome／Keep／LINE 等）での挙動。

## 3. android-ime（step1・step2）の流用可否

| 部品 | 場所（`VC/`） | 判定 |
|---|---|---|
| サーバー通信 `ConvertClient`（convert・learn、Cancel トークン、`Result`/`LearnOutcome`） | `ConvertClient.kt` 12–155 行 | **そのまま**。Android フレームワーク依存は `HttpURLConnection` と `org.json` のみ。ENDPOINT 固定（13 行）は設定化したい（候補） |
| 応答の採用規則 `Guard.pickResult`、長さ・空判定 `Guard.check`（上限 5000字） | `Guard.kt` 1–68 行 | **そのまま**（純粋ロジック＋単体テスト `GuardTest`） |
| 辞書ペア抽出 `LearnDiff.extract`（共通接頭・接尾を削る、各 1〜40 字） | `LearnDiff.kt` 21–59 行 | **そのまま**（server.js の learn の制限と同じ。テスト付き） |
| `/api/learn` の JSON 組み立て・解析 `LearnJson` | `LearnJson.kt` | **そのまま** |
| 世代管理 `ImeLogic.GenerationTracker`、`canApplyResult`、`assembleFullText` | `ImeLogic.kt` 9–60 行 | 流用可。ただし Sumire には `editorMutationRevision` 等の既存の世代があるので**そちらに寄せる**のが筋 |
| Tailscale 判定 | `TailscaleCheck.kt` | 流用可（`Guard.isTailscaleIpv4` に依存）。**要確認**: 「繋がっていない側に倒す」仕様のため、VPN の表示方法が違う端末で誤判定しないか |
| 履歴 `HistoryStore`/`HistoryRepository` | 274 行 | 任意。元に戻すを Sumire 既存履歴で賄うなら不要（2 参照） |
| IME 本体 `VoiceCleanerImeService`（読み取り 360–394 行、置換 396–430 行、起動 267–357 行） | | **書き直し**。Sumire の `IMEService` の上に載せるので、読み取り・置換は 2 の Sumire 流儀へ。特に `replaceFullText`（406–429 行）は `ic.setSelection(0, extracted.text.length)`（418 行）で `startOffset` を無視しており、AGENTS.md §1-3 の規則に反する。パスワード欄判定（189 行）は Sumire 側に既存のものがあるはず（要確認） |
| 修正ダイアログ `CorrectionDialogActivity`（元文／修正文／from・to／auto チェック／「登録」「登録してコピー」） | 287 行 | **ロジックは流用、UI は再利用ほぼそのまま可**。コードだけで組んだ素の View なので Sumire のテーマ・フォントに合わせるなら書き直し。Intent の入口（`EXTRA_BEFORE/AFTER/SOURCE`、35–40 行）は呼び出し元に依存しないので、ツールバーのボタンからそのまま起動できる。`Activity`（Theme 指定なし）なので Sumire 側のテーマと合わせる作業は要る |
| フローティングボタン `FloatingLogic`・`VoiceCleanerAccessibilityService` | 131・712 行 | **今回は不要**。Sumire のキーボード上にツールバーを置く方針ならアクセシビリティ権限は要らない |
| `network_security_config.xml`（cleartext は 100.86.35.27 のみ許可） | `res/xml/` | 流用可。ただし Sumire は `usesCleartextTraffic="true"` が全体に付いている（`AndroidManifest.xml:35`）ので、**そちらを絞るかは設計判断**（候補） |

**重要な前提差**: Sumire の manifest に **`INTERNET` 権限が無い**（`AndroidManifest.xml` 全体に無い）。README が「INTERNET 権限なし・完全オフライン」を売りにしている（`README.md:42, 387, 422, 477`）。Voice Cleaner 連携を入れるには追加が要り、README の記述と矛盾する。フォークでの方針は設計判断（候補: ① 全フレーバーに追加し README を直す、② 専用フレーバーに分けて `src/<flavor>/AndroidManifest.xml` に追加）。android-ime 側は 4–5 行目で `INTERNET`・`ACCESS_NETWORK_STATE` を宣言している。Sumire の manifest は `ACCESS_NETWORK_STATE` を `tools:node="remove"`（8–10 行）で削っているので、`TailscaleCheck` が使う `NetworkInterface` は権限不要で動くが、`ConnectivityManager` 系を使うなら注意。

## 4. リアルタイム表示

**結論**: Sumire には音声入力が**すでにあり**、途中結果を入力欄に出す部分も実装されている。ほぼ流用で済み、新規実装は「整える」の呼び出しをいつ挟むかの設計だけ。

- 口: ツールバーの `ShortcutType.VOICE_INPUT`（`ShortcutType.kt:113`）→ `handleShortcutAction` 30994 行 → `startVoiceInput`（`IMEService.kt:10433–`）。
- 認識エンジン: Android `SpeechRecognizer`（`IMEService.kt:884`、生成 4810–4813 行、10493–10494 行）。セッション制御は `P/ime_service/voice_input/SystemVoiceInputSessionController.kt`。
- **onPartialResults は実装済み**: `SystemVoiceInputSessionController.kt:327–346`。最初の候補を取り、設定の変換（`settings.transform`）後に `onPartialText(...)` を呼ぶ。
- それを入力欄に出す部分: `IMEService.kt:10205–10224` `updateVoicePartialText`。**`preeditState.transition(nextInput = transformed, nextTail = "")`** で preedit（= 入力欄の composing 文字）を更新する。つまり質問の「onPartialResults → setComposingText で入力欄に直接」は**すでにこの形で成り立っている**（preedit が composing として反映される。AGENTS.md の不変条件に沿った経路）。
- 確定時: 区切りごとの確定は `handleFinalizedVoiceSegment`（10256–）。ここで「読み」付きの候補表示まで行う（読みの推定 `estimateReadingFromSurface` を使用、`IMEService.kt:10294` 付近、`KanaKanjiEngine.kt:1910`）。
- 補助 UI: 音声バー `voice_input_bar_container`（`main_layout.xml:87`）に `VoiceInputStatusViewController`（`voice_input/VoiceInputStatusViewController.kt:169`）が状態・音量を表示。パスワード等では `DIRECT_COMMIT` 分岐で composing を使わない（10213 行）。
- 流用の設計候補:
  - 音声入力の確定後（または停止時）に「整える」を自動で呼ぶ → `handleFinalizedVoiceSegment` の後ろにフックするか、停止後にツールバーのボタンで手動。
  - 途中経過を整えて見せる（整え済みを preedit に出す）のは、サーバー往復（読み取り 30 秒上限、`ConvertClient.kt:68`）があるため現実的でない。途中は生のまま、確定後に整える、が素直（候補）。
- **入力欄に直接出せない場合の代替**: 既存の音声バー（87 行）か、`CandidateSurfaceHost`／フローティング候補窓（`floating_candidate_layout.xml`）に重ねる。新規に作るなら音声バー側に TextView を 1 つ足すのが最小。一方、入力欄が composing を受け付けない欄（`DIRECT_COMMIT`）では途中経過は出ない（10213 行）。この場合にだけ音声バーに出す、という切り分けが可能（候補）。
- Gemma（AI）音声入力の経路もある（`startVoiceInput` 10439–、full 版のみ `AppVariantConfig.hasGemma`）。そちらは録音後に一括なので途中表示は無い。
- **Windows 版との共通点**: Windows 版は `voice-cleaner-app` の `notsuba26/pc-inplace-rewriter` ブランチにある PowerShell のホットキー常駐（`desktop/voice-cleaner-hotkey.ps1`、`desktop/lib.ps1`）で、IME ではない。共通で使えるのは**サーバー API（/api/convert・/api/learn・/api/dictionary）と、差分ペア抽出の考え方**（`lib.ps1:101` `Get-DiffPairs` と Kotlin の `LearnDiff` が対応）、整える→元文と見比べて辞書登録、の流れ。途中結果の表示（SpeechRecognizer / composing）は Android 固有で、Windows は音声入力側が OS（Win+H）なので同じ方法は使えない。
- 未確認: 実機での表示のちらつき・日本語認識エンジン（端末の Google 認識かどうか）による partial の出方の差。

## 5. Fork 候補のリンク（https://x.com/kzkhykw/status/2099406038655263173）

**結論: 投稿の中身は確かめられなかった。** 何のプロジェクトを指していたかは不明（推測しない）。

- WebFetch で X の URL を取得 → HTTP 402 で本文取得不可。
- 「kzkhykw GitHub Android keyboard fork」「kzkhykw 音声入力 キーボード」の Web 検索 → 該当なし。
- GitHub に同じ名前のアカウントはある（https://github.com/kzkhykw 、表示名 kazuki、公開 16 件）。ただし**同一人物かは確認できていない**（同じハンドル名というだけ）。
  - 音声系: `open-whisper-app` / `open-super-whisper`（デスクトップのリアルタイム音声認識＋AI アシスタント、ライセンス表示なし、最終更新 2025-07）、`AlwaysWhisper`（ローカル Whisper で字幕、ライセンス "Other"）、`jev-auto-ime`（Mac の入力モード自動切替、ライセンス "Other"）。
  - キーボード／Android／IME アプリ本体と言えるものは**見当たらない**（`jev-auto-ime` は Mac の入力モード切替ツールで、Android キーボードではない）。
- よって「ライセンス」「流用可否」も**不明**。オーナーに投稿の本文か、リンク先（リポジトリ名）を教えてもらうのが早い。教えてもらえれば LICENSE を確認できる。

## 6. 辞書の同期

**結論: 片方向（Voice Cleaner → Sumire）の取り込みならできる。両方向は難しい。**

### Sumire のユーザー辞書
- 持ち方: Room(SQLite) の `user_word` テーブル（`P/user_dictionary/database/UserWord.kt:16–28`）。列は `id` / `word`（単語）/ `reading`（読み）/ `posIndex`（品詞 0–11）/ `posScore`。`(word, reading)` に UNIQUE（20 行）。DB は `AppDatabase`（version 56、`P/database/AppDatabase.kt:92`）。
- 読み書き: `UserWordDao`（`UserWordDao.kt:11–80`、`insertStrict`＝重複は例外、`insert`/`insertAll`＝`IGNORE`、`getAllSuspend`、`delete`）、`P/repository/UserDictionaryRepository.kt`（`insertAll` 177 行、`allWordsSuspend` 168 行、変換用スナップショットの無効化 221 行）。
- 書き出し・取り込みの口: 設定画面のみ（`P/setting_activity/ui/user_dictionary/UserDictionaryFragment.kt`）。JSON は Gson で `List<UserWord>` を書き出し（175 行）・読み込み（293–302 行）。他 IME 形式（Google 日本語入力／Microsoft IME のテキスト）は `OtherDictionaryUserWordParser.kt`（`reading` が全てひらがな＋記号でなければ**捨てる**: 119 行、`posScore` は 5000 固定: 10 行）。手入力の追加は `posScore = 4000`（`UserDictionaryFragment.kt:455–460`）。
- **外部アプリから読み書きする口は無い**（ContentProvider／公開 API／インテントは見当たらない）。同期するならフォーク側で自前に作る必要がある。
- 参考: 内部でも別系統に「システムユーザー辞書」（`SystemUserDictionaryRepository.kt`）や学習辞書がある。今回の比較対象は `user_word`。

### Voice Cleaner の辞書
- 形: `{ version, note, entries:[{from, to, tier:"auto"|"candidate", note}], unknownPatterns:[{pattern, note}] }`（`dictionary.example.json`、server.js `normalizeDict` 30–37 行）。`from` が事実上のキー（POST は同じ from を置き換える: 220–236 行、DELETE 267 行〜、PATCH 280 行〜）。tier 不正は candidate 扱い（server.js:33）。
- API: `GET /api/dictionary`（217 行）全件、`POST /api/dictionary`（220 行）1 件追加、`POST /api/learn`（238 行）ペア複数追加（from/to は trim 後 1〜40 字、tier 省略で candidate、note は「編集から学習」固定）、`PATCH`/`DELETE`。
- `from` は**音声認識の誤変換の表記**（カタカナ「ウィスパーラージュ」、漢字「開業」など）で、読み（ひらがな）ではない。`to` は置換先の文字列。

### 食い違い（特に重要）
1. **読みが無い**: Sumire の `reading` は**ひらがな必須**（入力は読みで引くため。取り込みも全ひらがなでなければ捨てる）。Voice Cleaner の `from` はカタカナ・漢字混じり・英数字（例: `AI談`、`Noofy`）で、そのまま `reading` には入らない。
   - カタカナ→ひらがなは機械的に変換できる（例: ウィスパーラージュ → うぃすぱーらーじゅ）。
   - 漢字を含む `from`（開業、表スクエア、AI談、実証機能）は、読みの推定が要る。Sumire には `KanaKanjiEngine.estimateReadingFromSurface`（`KanaKanjiEngine.kt:1910–1935`）があり、表記から読みを推定できる（音声確定時に使用: `IMEService.kt:10294` 付近）。ただし精度は未確認、英字は無理。
   - 取り込む向きでは、「Sumire の `word` ＝ Voice Cleaner の `to`、`reading` ＝ `from` の読み」とするのが自然（正しい表記 `to` を、`from` の読みで出せるようにする）。つまり**変換辞書としては意味が逆**で、Voice Cleaner は「誤認識 → 正しい語」、Sumire は「読み → 表記」。同期の意味づけ自体が設計判断（候補: ① 取り込んで `to` を打鍵で出せるようにする、② 取り込まない）。
2. **tier の相当物が無い**: `auto`/`candidate` に当たる列が Sumire に無い。`posScore`（小さいほど優先、`UserWordDao.kt:39`）で候補の出やすさを変えることはできるが、「自動置換」の意味にはならない。取り込むなら tier は捨てるか、`posScore` で表現する（候補）。
3. **逆方向（Sumire → Voice Cleaner）**: `word`/`reading` から `from`（誤認識の表記）は作れない。Sumire のユーザー辞書は「正しい語」の集まりで、「誤認識された表記」の情報を持たないので、`to` の候補にはなるが `from` が決まらない。
4. **キーの違い**: Sumire は `(word, reading)` で一意、Voice Cleaner は `from` で一意。同じ `to` に複数の `from` がある場合の扱い（Sumire では reading が違えば別行になるので複数入れられる）。
5. **削除・更新の伝播**: `user_word` に更新日時列が無い（`UserWord.kt`）ので、変更検出ができず、差分同期ができない。全件比較か、取り込んだ行を印で管理する別テーブルが要る。
6. **通信**: `GET /api/dictionary` は読み取りのみなので安全だが、取り込みを自動にするなら `INTERNET` 権限（3 参照）が前提。

### 判定の整理
- Voice Cleaner → Sumire の**一方向取り込み**: 可能（`GET /api/dictionary`＋ `UserDictionaryRepository.insertAll`）。カタカナ・ひらがなの `from` は確実、漢字入りは推定頼みで取りこぼしが出る。
- 両方向: **難しい**（上の 1・3・5 のため。特に Sumire 側から `from` を作れない）。
- 「修正して辞書に登録」は、Voice Cleaner 側（`POST /api/learn`）へ送るだけで足りる。Sumire の辞書に同時に入れたいなら、その時点で読みを `LearnPair.from` から作る（または手入力）。

## 7. Sumire のライセンスとフォーク時の遵守事項

- ライセンス: **MIT License**、`Copyright (c) 2024 Kazuma Naka`（`LICENSE` 1–3 行、`README.md:402, 493`）。上流は KazumaProject/JapaneseKeyboard（README のリリースバッジの参照先）。
- MIT の遵守事項: **著作権表示と許可文を、ソースにも配布物にも含める**。改変・再配布・商用利用・クローズド化は可。無保証。フォークでも `LICENSE` を残し、自分の著作権行は**追記**する（置き換えない）。
- 辞書データ・モデル・依存は**別条件**: `THIRD-PARTY-NOTICES.md` の冒頭に「アプリのコードは MIT だが辞書データは出典ごとの条件が適用」とある。含まれるもの: Wikipedia 由来（表示・継承条件）、Neologd（Apache 2.0＋追加の謝辞）、人名・地名（Apache 2.0／日本郵便）、Mozc の文脈 ID、英語辞書（`ENGLISH_DICTIOANRY_LICENSE`）、`zenz` の GGUF モデル（`README.md:308`）、Gemma。**配布する APK にこれらが入る限り、`docs/licenses/` と `app/src/main/assets/licenses/` の通知を残す**。出典の一部は上流自身が「未確認」と明記している（THIRD-PARTY-NOTICES.md）ので、再配布の責任範囲は設計時に確認が要る（法的判断は本調査の範囲外）。
- 名前・商標: MIT は名前の使用許諾を含まない。Phase 1 で `applicationId` とアプリ名を分離済み（`app/build.gradle:50`、コミット 9ca419a）。アプリ名・アイコン・Play ストアの商標的な部分は上流と区別する（候補: 説明文で「Sumire のフォーク」と出自を書く）。
- 本家更新との付き合い: `docs/dev-branch-operation.md` と `AGENTS.md`（IME の不変条件、`IMEService.kt` 編集のたびに契約テストを回す）に従う。IMEService への追加は最小にして、新規コードは別パッケージに置く（1 参照）。
- 今回の拡張で守る点: `INTERNET` 権限追加は README の「ネットワーク権限なし」表記と矛盾するので表記の更新が要る（3 参照）。プライバシー面では「入力欄の文をサーバーへ送る」機能になるため、パスワード欄（`DIRECT_COMMIT`／`isPasswordInputType`）では絶対に送らない仕様を維持する。

---
### 未確認・確かめられなかったこと（まとめ）
- 5: X 投稿の本文・フォーク候補の実体とライセンス。
- 実機での各アプリの挙動（2・4）、`estimateReadingFromSurface` の読み推定精度（6）、Tailscale 判定の端末差（3）。
- 本番サーバーへは一切リクエストしていない（server.js のソースだけ読んだ）。`gemini-api-key.txt` と `dictionary.json` は開いていない。
