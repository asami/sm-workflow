# OpenAI API 向け依頼情報のレビューと修正案 — 2026-12-29

対象は sm-workflow-dev の development 360eccc4 と textus-ai-core 9e49e0c9。Phase 36 の資料選択・分割と [仕事分類の設計](2026-12-29-work-purpose-model-routing.md) の接続を静的に確認した。以下の再現例はこれから自動化する受入条件。実 API での発生件数は未計測。

## 1. P1　仕事の目的がモデル選択まで届かない

**発生条件**　通常の Step レビューと Phase 統合レビューを同じ independent-review として送る。WorkflowAiDispatch._dispatch_wire_c の ai.task.generic には workKind と reasoning があるが、workPurpose、executionClass、independenceRequired、claudeAllowed がない。AI Core の AiWorkRouting._legacy は旧レビューを最低 advanced-thinking に引き上げる。通常レビューでも日次100万枠を使い切った後に Terra を選べず、AI Core の Claude 経路も既定で無効になる。sm-workflow 独自の Claude 起動は別に存在する。

**修正**　発行時に目的・クラス・独立性を型付きで確定し、GenericWork → Work → ai.task.generic に渡す。既存の業務目的文は保持する。通常のネイティブレビューは GoalPhaseNativeWorkContinuation._invoke_native_review で発行済みクラスを参照する。GoalPhaseApiReview の別経路に残る standard-work 固定も合わせて解消する。reasoning と executionClass の値は同じ判定から作る。Claude の実行許可は呼出元の許可と利用可能な経路から決め、AI Core と既存 CLI 経路による重複起動を防ぐ。

```json
{
  "workKind": "independent-review",
  "workPurpose": "integration",
  "executionClass": "advanced-thinking",
  "reasoning": "advanced-thinking",
  "independenceRequired": true,
  "claudeAllowed": true
}
```

**回帰**　WorkflowAiResponseAdmissionSpec と送信直前の Record を捕捉する試験で、同じ候補の implementation、focused-rereview、integration を比較する。100万枠不足・1,000万枠ありのとき、通常は Terra が候補、高難度は全試行で Terra 呼出し0。Claude 不許可時の起動0、許可時の同一依頼の二重起動0。追加取得と訂正でも分類を保持し、分割後の統合判断には統合用のクラスを適用する。

## 2. P2　追加資料の選択と最終送信でサイズの数え方が違う

**発生条件**　GoalPhaseNativeReviewAttempt.prepareItemsFollowup が呼ぶ GoalPhaseBoundedContext.followupFitting は followupById の retained=false を使う。初回本文を計上した後で、GoalPhaseNativeWorkContinuation._evidence_review_round が前回応答を参照できるか判定する。参照可能な場合も、初回350 KiBと追加200 KiBの合計で候補を落とし得る。逆に、要求の包み、追加入力の指示、未送信ID等を付けた最終本文が上限を超えると、followupPrompt は再選択せず終了する。

**修正**　前回応答を同じ候補・依頼・プロバイダーに結び付けて再利用できるか一度だけ解決し、その結果を選択と送信で共有する。実際の能力を確認できない場合は必要な初回文脈を再掲する。各候補集合で最終プロンプトを作り、UTF-8 バイト数を測る。超過時は必須条件を優先して収まる集合を選び直し、未提供IDと未判定条件を保持する。ローカルは各回の全文100,000バイト、API は各回最大512 KiBかつ設定上限以内。文脈長と入力・出力の予約は AI Core で別途判定し、利用量は全往復を集計する。

**回帰**　WorkflowEvidenceSelectionSpec と WorkflowEvidenceIntegrationSpec に、前回参照あり／なし、最終本文が上限ちょうど／1バイト超過、日本語、最初の要求だけが大きいケースを追加する。参照なしで初回情報を欠落させず、必須資料が入らなければ accept を許さない。実機で前回参照が使えたかを区別して記録する。

## 3. P2　分割レビューの接続情報が同一IDに潰れる

**発生条件**　A.scala の同じ宣言を B.scala のグループ2と3が別の行から呼ぶ。WorkflowEvidenceSplit._links では利用グループを区別するが、joining の ID は名前・宣言ファイル・利用ファイルだけで、offered.distinctBy(_.identity) で片方が消える。同一部分内でも find は先頭の利用行しか拾わない。

**修正**　宣言元の位置、利用先の位置、双方のグループ番号、名前を一つの構造化キーにし、収集・重複排除・資料ID・追加取得で同じキーを使う。利用行を列挙し、同一の接続だけを除く。予算内に並べられない場合は未提示の参照位置をマニフェストに残す。保存済み分割結果の再利用時は、旧形式で失われた参照を提示済みと数えない。

**回帰**　WorkflowEvidenceSplitSpec で上例に加え、同一グループの複数行と同名宣言を検証する。分割前に期待した参照位置の集合と、統合依頼の本文・取得可能な資料から復元した集合を比較する。後の利用箇所だけに不整合がある例を入れる。

## 4. P2　統合レビューで各指摘の1,500文字以降が欠落する

**発生条件**　WorkflowEvidenceSplit.joining は summary、各 finding、各条件の detail に _short を適用する。末尾にある再現条件、修正案、他グループとの整合条件が失われる。blocking と admits は未解決のグループを含む合格を防ぐが、統合担当は省略部分を判断に使えない。

**修正**　最終入力に収まる場合は全文を渡す。超過時は重大な指摘、根拠、未達条件を優先し、要約には同じ候補・グループ・指摘番号に結び付く全文参照を付ける。既存の保存済み結果からサーバー側で解決し、API へは要求された本文を渡す。任意のローカルファイル参照は受け付けない。必要な全文を回収できない場合は未判定として残す。

**回帰**　WorkflowEvidenceSplitSpec で1,500文字の境界直後に唯一の発生条件を置き、余裕がある場合の全文保持と、超過時の追加取得を確認する。日本語・絵文字を含め、別候補の参照拒否、回収不能時の合格防止、元の指摘と条件IDの一致も確認する。

## 実施順と完了判定

1 を先に通し、2 の最終入力計測を 3・4 の統合依頼にも使う。既存の分割レビューと追加取得の上限を維持する。通常の Step と大規模な Phase の各1例で、候補、依頼分類、選択経路、各回の送信バイト数、入力・出力の総トークン数、未提供ID、指摘の引き継ぎ、正式採否を追跡する。実行ログは作業用 target に保存する。
