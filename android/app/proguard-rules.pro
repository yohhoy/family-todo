# プロジェクト固有の R8 / ProGuard ルールをここに書く。

# ウィジェットのボタンの処理。Glance が、押されたときにクラス名から引数なしのコンストラクタで作る。
# Glance 1.2.0 に付いているルールはクラスだけを残すので、コンストラクタが消え、リリース版だけ押しても何も起きなくなる。
# 残っていることは scripts/check_release.sh で確かめる
-keepclassmembers class * implements androidx.glance.appwidget.action.ActionCallback {
    <init>();
}
