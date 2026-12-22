# Crescode for JetBrains

[English](README.md)

[Crescode](https://github.com/H0td0gd0g/crescode) の設計図を、コードの横に表示するプラグインです。
CLion、PyCharm、IntelliJ IDEAなど、JetBrainsのIDE（2026.2以降）で共通に使えます。確認したのはCLion 2026.2とPyCharm 2026.3です。

- ファイルと関数を、状態と完了率つきで一覧にする
- 関数をダブルクリックするかEnterを押すと、コードの定義に移動する
- 右クリックで状態を変えると、Crescodeに保存される。ブラウザでの変更も数秒で反映される
- 設計図にあってコードにない関数に「コードになし」と表示する。「完了」なのにないものは警告の印になる

## 使う

1. Crescodeを起動する（新しい版が必要）
2. IDEの「設定 > プラグイン」で、歯車から「ディスクからプラグインをインストール」を選び、[`crescode-jetbrains-0.1.1.zip`](https://github.com/CrescodePlugins/crescode-jetbrains/releases/latest) を指定する
3. コードのプロジェクトを開き、右端の月のアイコンを押す
4. プロジェクトを選ぶ（Crescodeでパスワードを使っている場合は、先にログインする）

選んだプロジェクトは、コードのプロジェクトごとに記憶します。ポートを変えた場合は、「設定 > ツール > Crescode」のアドレスを直します。

## 関数の探し方

設計図のファイル名（`api/auth.py`）と関数名（`login`、`User.save`、`User::save`）を手がかりに、コードの文字を調べます。
対応する言語は、Python、C、C++、JavaScript、TypeScript、Java、C#、Go、Rust、Kotlin、Swift、Ruby、PHP、Lua、Dart、シェルです。
ほかの言語では、名前が最初に出てくる行に移動します。

マクロで作られる関数や、特殊な書き方の関数は見つからないことがあります。

## 通信

このPCのCrescode（`localhost` か `127.0.0.1`）とだけ通信します。コードの内容はどこにも送りません。
パスワードは保存せず、接続用のキーだけをIDEのパスワード保管機能に入れます。

## 開発

JDK 25が必要です。`-PidePath` を省くと、IntelliJ IDEAをダウンロードして使います。

```sh
./gradlew buildPlugin -PidePath=/opt/clion   # ZIPを build/distributions に作る
./test.sh -PidePath=/opt/clion               # 本物のCrescodeと組み合わせたテスト（Dockerが必要）
./gradlew verifyPlugin -PidePath=/opt/clion -PcheckIdes=/opt/clion,/opt/pycharm   # IDEとの互換性
```

## ライセンス

[Apache License 2.0](LICENSE)
