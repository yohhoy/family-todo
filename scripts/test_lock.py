#!/usr/bin/env python3
"""Android と Firebase のエミュレータを使うコマンドを、この PC で同時に1つだけ動かす。

    scripts/test_lock.py [--wait] -- <コマンド> [引数...]

テストのたびにエミュレータの中身を消すため、複数のセッションや worktree から同時に流すと互いのデータを壊す。
- 使用中なら、使っている処理を表示して 75 で終わる。--wait を付けると、空くまで待つ
- 順番待ちの間から、終わって2分後まで、Mac の自動スリープを防ぐ（スリープするとテストが止まり、時間切れで失敗する）
- ロックは flock なので、途中で強制終了しても残らない
"""
import fcntl
import os
import shutil
import signal
import subprocess
import sys
import time

# worktree や TMPDIR が違っても同じファイルを見る
LOCK = f"/tmp/family-todo-test-{os.getuid()}.lock"
HELD = "FAMILY_TODO_TEST_LOCK"  # ロックの中で動いていることを、子のスクリプトに伝える
IN_USE = 75
LINGER_SECONDS = 120  # 終わったあともスリープを防ぎ続ける秒数


def keep_awake() -> None:
    """この処理が動いている間と、そのあと LINGER_SECONDS 秒は、自動スリープを防ぐ。

    長く操作のない Mac は、防止が一瞬でも切れるとすぐスリープに入り始め、そのあとで防止し直しても止まらない。
    前のテストの防止が切れてから次が防ぎ始めるまでに隙間ができないよう、前後を重ねる。
    """
    if not shutil.which("caffeinate"):
        return
    watch = 'while kill -0 "$1" 2>/dev/null; do sleep 2; done; sleep "$2"'
    # 呼び出し元の出力やプロセスグループを持ち続けると、終わったあとも呼び出し元が待たされるので切り離す
    subprocess.Popen(
        ["caffeinate", "-i", "sh", "-c", watch, "keep-awake", str(os.getpid()), str(LINGER_SECONDS)],
        stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True,
    )


def main() -> int:
    args = sys.argv[1:]
    wait = args[:1] == ["--wait"]
    if wait:
        args = args[1:]
    if args[:1] != ["--"] or len(args) < 2:
        print("使い方: scripts/test_lock.py [--wait] -- <コマンド> [引数...]", file=sys.stderr)
        return 2
    command = args[1:]

    # Python が開いたファイルは子に引き継がれないので、残り続けるデーモン（Gradle など）がロックを持ち続けない
    lock = open(os.open(LOCK, os.O_RDWR | os.O_CREAT, 0o600), "r+", encoding="utf-8")
    announced = False
    while True:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            break
        except BlockingIOError:
            if not announced:
                lock.seek(0)
                print(f"エミュレータは別のテストが使用中です: {lock.read().strip()}", file=sys.stderr, flush=True)
                if not wait:
                    print("空くまで待つなら --wait を付ける", file=sys.stderr)
                    return IN_USE
                print("空くまで待ちます", file=sys.stderr, flush=True)
                announced = True
                keep_awake()
            time.sleep(2)

    lock.seek(0)
    lock.truncate()
    lock.write(f"PID {os.getpid()}、{time.strftime('%m-%d %H:%M:%S')} 開始、{os.getcwd()}、{' '.join(command)}\n")
    lock.flush()

    if not announced:
        keep_awake()

    child = subprocess.Popen(command, env={**os.environ, HELD: "1"})
    signal.signal(signal.SIGTERM, lambda *_: child.terminate())
    signal.signal(signal.SIGHUP, lambda *_: child.terminate())
    signal.signal(signal.SIGINT, signal.SIG_IGN)  # Ctrl-C は子にも届く。後片付けが終わるまで待つ
    code = child.wait()
    return code if code >= 0 else 128 - code


if __name__ == "__main__":
    sys.exit(main())
