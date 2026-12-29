# 抽象仕事の分類とレビュー依頼の発行 — 2026-12-29

## 共通契約案 v1

対象は textus-ai-core d7619db5（0.2.4-SNAPSHOT）と sm-workflow 51942593。以下は開発仕様。モデルの利用資格は運用設定と実際のプロバイダー能力で確認する。

sm-workflow が仕事を判定し、AI Core が送信先・モデル・推論強度を選ぶ。既存の WorkKind と公開の Record 境界を生かし、内部は型付きの値にする。以下は新規依頼の論理フィールド例。既存の業務目的文 purpose は別に保持する。

```json
{
  "workKind": "independent-review",
  "workPurpose": "integration",
  "executionClass": "advanced-thinking",
  "independenceRequired": true
}
```

workKind は処理、workPurpose は判断対象、executionClass はこの依頼に必要な判断の難しさ。independenceRequired は実装者からの独立性制約。既存の実装担当・候補・証跡の照合を併用する。モデル名の相違だけで独立性を立証しない。Step、Phase、Session、候補、前回指摘は呼出元が管理する。

| workKind | workPurpose と標準の実行クラス |
| --- | --- |
| strategic-design | phase-strategy D、step-strategy A、implementation-design A |
| implementation | new-code W、modify-code W |
| compiler-repair | compiler-diagnostic S |
| program-repair | test-failure W、review-finding W、unexplained-failure A |
| independent-review | implementation W、design A、integration A、focused-rereview W、merge W、architecture A |
| scoped-analysis | root-cause A、impact W |
| classification / extraction | classification L / extraction L |
| task-instruction-generation | work-instruction W |

L = simple-work、S = simple-thinking、W = standard-work、A = advanced-thinking、D = deep-thinking。既存の5段階を使う。難易度は目的ごとの初期値から実際の依頼で補正する。未知の欠陥探索、互換性・永続化・トランザクション境界に及ぶレビューは最低 A。限定再レビューは指摘・修正範囲・確認方法が閉じた場合だけ。新しい影響があれば元の目的で再分類する。

新規の不正な組み合わせは送信前に具体的に拒否。旧 review / independent-review は既知の目的・クラスを復元し、判断不能なら高難度扱いで Terra を除外する。旧 repair / generic は従来の契約を維持する。既存の発行済み依頼、会計、受理済み結果を再解釈しない。実際の wire 名・版と移行例は AI Core の納品時に両者で照合する。

## 送信経路と実装手順（Claude Code 担当）

1. WorkflowAiThinkingPolicy の ReviewStep / ReviewPhase / Review / RepositoryReview は発行元として残す。現在はすべて IndependentTechnicalReview に集約される。共通の分類関数に発行元、受入条件、指摘、候補差分、影響範囲、既存の実行クラスを入力し、上記4項目を返す。既存の難易度が高ければ保持する。
2. Step の初回確認は implementation、Phase 締めは integration、RepositorySync の統合差分は merge、DelegateTask と単独修正は実際の確認対象から判定する。設計の妥当性は design、構造・境界・過剰チェックは architecture。履歴があるだけでは focused-rereview にしない。前の問題IDと修正差分が対応し、未確認範囲がなく、新しい境界に及ばない場合だけ絞る。証拠の追加取得は同じ依頼の続きであり、目的を変えない。
3. GoalPhaseApiReview.scala の GenericWork 生成2箇所（基準版1061、1083）の standard-work 固定を解消する。事前選択、投入、追加資料、再試行、代替経路まで同じ判定を使う。WorkflowAiDispatch の GenericWork → intent → Record で既存 reasoning にも同じクラスを渡す。実際の公開形式は AI Core 納品の例を使う。モデル名を抽象依頼の requestedModel に固定しない。
4. RepositorySyncNativeMergeReview の priorReview / repairDelta、StandaloneFix と DelegateTask の Review、GoalPhase の戦略設計・実装・各修復にも共通変換を使う。既存の分類・抽出・分析・指示生成は既存の利用可否を保つ。API、CLI、Codex のどれでも実装者からの独立性と元の受入条件を保持する。
5. GoalPhaseApiReview._matches_daily_model_group の固定列挙を、AI Core が返す利用区分・pool・試行・実モデルを実際の依頼と照合する形に移す。旧結果は従来の契約で読む。新しい日次モデルを sm-workflow 側で列挙し直さない。分類と送信先の記録は同じ試行で追跡し、レビューの受理は既存の候補・条件ID・結果評価器で行う。

## モデル対応表の利用側の期待値

正本は textus-ai-core の同日同名 journal と組み込み設定。下表は結合試験の期待値。sm-workflow に優先順の実装を複製しない。適用可能なローカル LLM が先行し、各列は既存の許可範囲で使う。

| 代表依頼 | 100万 | 1,000万 | プリペイド | CLI |
| --- | --- | --- | --- | --- |
| 通常実装レビュー、限定再レビュー、通常マージ | Astra | Terra | Sol medium 相当 | Sonnet |
| 設計・統合・構造レビュー、高難度の全レビュー | Astra | 禁止 | Sol high 以上相当 | Opus |
| ソース修復 | 無効 | Terra | クラス設定 | Sonnet |
| 戦略設計 | Astra | 無効 | 無効 | 許可時 Opus |

## 結合受入れと引き継ぎ

- AI Core の更新前に分類関数と送信直前の Record をテストする。納品後は実際にロードした版と公開契約を確認し、通常経路を通す。未対応の旧ランタイムに新規高難度レビューを通常扱いで渡さない。
- 同じ Step でも局所修正 W と永続化設計 A を比較する。Phase 統合 A とその限定再レビュー W、マージの競合解消による影響拡大、DelegateTask の独立確認を含める。初回・再試行・追加取得で分類が意図せず変わらないこと。
- 100万不足、1,000万余裕のとき通常は Terra、高難度は Terra 呼出し0。無料限定で有料呼出し0。許可された代替先がなければ理由を保持する。難易度不明の旧レビューが通常に降格しないこと。
- 実行結果の受理まで、発行した目的・難易度、送信直前の値、provider-routing.jsonl の選択・除外理由、実モデル、採否を同じ試行で照合する。資格未確認の 6.1 Sol は保留する。実機未確認とテストダブルでの確認を明記する。
- Phase 36 の資料サイズ・出力上限・評価器・追加取得・計測を維持する。利用量は全試行の合計と採用件数を目的別に比較する。参照 [12月25日の検証資料設計](2026-12-25-bounded-review-evidence.md)。
