#!/usr/bin/env bash
# 動作確認用のダミーデータをエミュレータに入れる。使い方は seed.py の先頭を見る
exec python3 -I "$(dirname "$0")/seed.py" "$@"
