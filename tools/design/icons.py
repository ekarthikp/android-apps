#!/usr/bin/env python3
"""Generates app/src/main/java/com/karthik/unicorn/Icons.kt from Google's Material Symbols Rounded (Apache 2.0).

    npm install @material-symbols/svg-500          (in any folder)
    python3 tools/design/icons.py <that folder>/node_modules/@material-symbols/svg-500/rounded

Names on the left are what the app uses (Ic.Folder); on the right is the Material Symbols file name.
A "-fill" suffix picks the filled version. Icons marked with "~" flip in right-to-left languages.
"""
import os, re, sys

MAP = """
Folder folder
FolderFill folder-fill
FolderOpen folder_open
NewFolder create_new_folder
FolderStar folder_special
File draft
Doc description
Image image
ImageFill image-fill
Video movie
VideoFill movie-fill
Music music_note
Android android
Archive folder_zip
Unzip unarchive
Copy content_copy
Cut content_cut
Paste content_paste
Move drive_file_move
SdCard sd_card
Usb usb
Eject eject
Back10 replay_10
Forward10 forward_10
Captions closed_caption
AudioTrack graphic_eq
Fit fit_screen
Phone mobile
Download download
Upload upload
Grid grid_view
ListView view_list
Sort swap_vert
Eye visibility
EyeOff visibility_off
Chart donut_large
History history
Apps apps
SelectAll select_all
Shield shield
ShieldLock shield_lock
Storage hard_drive
Save save
SaveAs save_as
Play play_arrow-fill
Pause pause-fill
SkipNext skip_next-fill
SkipPrev skip_previous-fill
Tab tab
Tag sell
Terminal terminal
Sparkle star_shine
SparkleFill star_shine-fill
Broom mop
Fingerprint fingerprint
Swap swap_horiz
Columns splitscreen_right
Hex hexagon
Close close
Search search
MoreVert more_vert
MoreHoriz more_horiz
ChevronRight chevron_right ~
ChevronLeft chevron_left ~
Lock lock
LockOpen lock_open
Warning warning
Share share
Delete delete
DeleteForever delete_forever
Restore restore_from_trash
Check check
Refresh refresh
Up keyboard_arrow_up
Down keyboard_arrow_down
Back arrow_back ~
Forward arrow_forward ~
Star star
StarFill star-fill
Info info
Clear close
Settings settings
Edit edit
Rename drive_file_rename
Add add
Remove remove
Menu menu
Home home
HomeFill home-fill
Send send ~
CheckCircle check_circle-fill
Circle radio_button_unchecked
DropDown arrow_drop_down
OpenNew open_in_new ~
Widgets widgets
WidgetsFill widgets-fill
Palette palette
PaletteFill palette-fill
Dice casino
Dropper colorize
Undo undo
Redo redo
Bolt bolt
BoltFill bolt-fill
Clock schedule
Pin keep
PinFill keep-fill
NoteAdd note_add
NoteStack note_stack
Notes notes
EditNote edit_note
EditDoc edit_document
TextFields text_fields
FormatSize format_size
MatchCase match_case
Bold format_bold
Italic format_italic
Strike strikethrough_s
Bullets format_list_bulleted
Numbered format_list_numbered
Checklist checklist
Heading title
Link link
Quote format_quote
Code code
Json data_object
Table table
Wrap wrap_text
Focus center_focus_strong
Speak text_to_speech
Stop stop-fill
Print print
Shuffle shuffle
Photos photo_library
Camera photo_camera
Screenshot screenshot_frame
Chat chat
Drag drag_indicator
Hand pan_tool_alt
Swipe swipe
Vibrate mobile_vibrate
HandRight mobile_hand
HandLeft mobile_hand_left
Touch touch_app
Pencil stylus_note
Motion animation
Corner rounded_corner
Density density_medium
Layers layers
Compare difference
Inbox inbox
InboxFill inbox-fill
Heart favorite
HeartFill favorite-fill
Airplane flight
WifiOff wifi_off
Verified verified_user
Sync sync
Error error
Cancel cancel
Filter filter_list
Tune tune
Calendar calendar_today
Scale straighten
Everywhere travel_explore
InsideFile find_in_page
Sun light_mode
Moon dark_mode
Contrast contrast
AutoBright brightness_auto
Export ios_share
Bookmark bookmark
Help help
License license
Policy policy
Memory memory
Brain psychology
Duplicate file_copy
Hourglass hourglass_empty
Emoji add_reaction
Wallpaper wallpaper
Blur blur_on
Keyboard keyboard
GoTo arrow_right_alt ~
Backspace backspace ~
Pdf picture_as_pdf
Slides slideshow
Web language
Book menu_book
Tv tv
Crop crop
Rotate rotate_right
Speed speed
Loop repeat
Fullscreen fullscreen
Subtitles subtitles
Pip picture_in_picture_alt
VolumeUp volume_up
Brightness brightness_6
Lab science
Wand wand_stars
Eraser ink_eraser
Flag flag
Celebration celebration
Leaf eco
Handshake handshake
Bulb lightbulb
Puzzle extension
Cube deployed_code
Wrench build
Label label
Skip redo
Reply reply
Percent percent
Function function
SortAz sort_by_alpha
Hash tag
Mic mic
"""

NUM = re.compile(r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")
ARGS = {'m': 2, 'l': 2, 'h': 1, 'v': 1, 'c': 6, 's': 4, 'q': 4, 't': 2, 'a': 7, 'z': 0}


def clean(d):
    """Rewrites path data with explicit separators and at most two decimals (safe for Compose's parser)."""
    out, i = [], 0
    while i < len(d):
        c = d[i]
        if c.isspace() or c == ',':
            i += 1
            continue
        if not c.isalpha():
            raise ValueError("bad path near " + d[i:i + 20])
        n = ARGS[c.lower()]
        i += 1
        nums = []
        while True:
            m = re.match(r"[\s,]*", d[i:])
            i += m.end()
            if i >= len(d) or d[i].isalpha():
                break
            if n == 7 and len(nums) % 7 in (3, 4):      # arc flags may be glued together
                nums.append(d[i])
                i += 1
                continue
            m = NUM.match(d, i)
            if not m:
                raise ValueError("bad number near " + d[i:i + 20])
            v = float(m.group())
            nums.append(("%.2f" % v).rstrip('0').rstrip('.') if '.' in "%.2f" % v else "%.2f" % v)
            i = m.end()
        out.append(c + " ".join("0" if x in ("-0", "") else x for x in nums))
    return "".join(out)


def main():
    src = sys.argv[1]
    root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    dst = os.path.join(root, "app/src/main/java/com/karthik/unicorn/Icons.kt")
    lines, missing, seen = [], [], set()
    for raw in MAP.strip().splitlines():
        p = raw.split()
        name, sym, mirror = p[0], p[1], "~" in p[2:]
        if name in seen:
            raise SystemExit("duplicate " + name)
        seen.add(name)
        f = os.path.join(src, sym + ".svg")
        if not os.path.exists(f):
            missing.append(name + "=" + sym)
            continue
        svg = open(f).read()
        assert 'viewBox="0 -960 960 960"' in svg, f
        d = clean("".join(re.findall(r'<path d="([^"]+)"', svg)))
        lines.append('    val %s by lazy { mk("%s", %s"%s") }' % (name, sym, "true, " if mirror else "", d))
    if missing:
        raise SystemExit("not found: " + ", ".join(missing))
    head = '''package com.karthik.unicorn

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Every icon in the app: Google Material Symbols Rounded, weight 500 (Apache 2.0).
 * GENERATED by tools/design/icons.py. Add an icon there, not here.
 */
object Ic {
    private fun mk(name: String, d: String): ImageVector = mk(name, false, d)

    private fun mk(name: String, mirror: Boolean, d: String): ImageVector {
        val b = ImageVector.Builder(
            name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 960f, viewportHeight = 960f, autoMirror = mirror,
        )
        val nodes = try { addPathNodes(d) } catch (t: Throwable) { addPathNodes("M200-760h560v560H200z") }
        b.addGroup(name = "g", translationY = 960f)
        b.addPath(pathData = nodes, fill = SolidColor(Color.Black))
        b.clearGroup()
        return b.build()
    }

'''
    tail = '''}

fun kindIcon(kind: FileKind): ImageVector = when (kind) {
    FileKind.FOLDER -> Ic.FolderFill
    FileKind.IMAGE -> Ic.Image
    FileKind.VIDEO -> Ic.Video
    FileKind.AUDIO -> Ic.Music
    FileKind.PDF -> Ic.Pdf
    FileKind.DOC -> Ic.Doc
    FileKind.SHEET -> Ic.Table
    FileKind.SLIDE -> Ic.Slides
    FileKind.TEXT -> Ic.Notes
    FileKind.CODE -> Ic.Code
    FileKind.WEB -> Ic.Web
    FileKind.APK -> Ic.Android
    FileKind.ARCHIVE -> Ic.Archive
    FileKind.MODEL -> Ic.Brain
    FileKind.OTHER -> Ic.File
}
'''
    open(dst, "w").write(head + "\n".join(lines) + "\n" + tail)
    print("%d icons, %d KB" % (len(lines), os.path.getsize(dst) // 1024))


main()
