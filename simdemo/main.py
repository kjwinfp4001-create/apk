# 영어 단어 앱 시연 — 휴대폰 2대(학생용·선생님용)를 한 창에 보여 줘요. GitHub 연결 없음.
import os
import sys

import webview

base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
os.chdir(base)

webview.create_window(
    "영어 단어 앱 시연",
    "web/index.html",
    width=1360,
    height=940,
    min_size=(960, 680),
    background_color="#1E1F22",
)
# 내장 서버로 열어야 두 휴대폰 화면이 단어를 주고받을 수 있어요
webview.start(http_server=True)
