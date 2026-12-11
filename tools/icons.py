# -*- coding: utf-8 -*-
"""Converts Google Material Symbols (Rounded, Apache 2.0) SVGs into Android vector drawables.

    python3 tools/icons.py PATH/TO/@material-symbols/svg-500/rounded
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app", "src", "main", "res", "drawable")
ICONS = {
    "ic_mic": "mic-fill", "ic_stop": "stop-fill", "ic_volume": "volume_up-fill", "ic_replay": "replay",
    "ic_lock": "lock-fill", "ic_fire": "local_fire_department-fill", "ic_bolt": "bolt-fill",
    "ic_zen": "self_improvement", "ic_headphones": "headphones-fill", "ic_hearing": "hearing",
    "ic_translate": "translate", "ic_voice": "record_voice_over-fill", "ic_wave": "graphic_eq",
    "ic_school": "school-fill", "ic_book": "menu_book-fill", "ic_trophy": "trophy-fill",
    "ic_check": "check", "ic_close": "close", "ic_play": "play_arrow-fill", "ic_search": "search",
    "ic_settings": "settings-fill", "ic_home": "home-fill", "ic_person": "person-fill", "ic_star": "star-fill",
    "ic_flight": "flight-fill", "ic_heart": "favorite-fill", "ic_back": "arrow_back", "ic_bulb": "lightbulb-fill",
    "ic_timer": "timer-fill", "ic_chevron": "chevron_right", "ic_info": "info-fill", "ic_bookmark": "bookmark-fill",
    "ic_bookmark_off": "bookmark", "ic_slow": "slow_motion_video", "ic_cards": "style-fill", "ic_chat": "forum-fill",
    "ic_expand": "open_in_full", "ic_lock_open": "lock_open_right-fill",
}

def main(src):
    for name, sym in ICONS.items():
        path = os.path.join(src, sym + ".svg")
        svg = open(path).read()
        d = re.search(r'\sd="([^"]+)"', svg).group(1)
        xml = f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="960"
    android:viewportHeight="960">
    <group android:translateY="960">
        <path
            android:fillColor="#FF000000"
            android:pathData="{d}" />
    </group>
</vector>
'''
        open(os.path.join(OUT, name + ".xml"), "w").write(xml)
    print(f"wrote {len(ICONS)} icons")

if __name__ == "__main__":
    main(sys.argv[1])
