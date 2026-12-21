# The Unicorn film

25 seconds, upright (1080 x 1920) and wide (1920 x 1080). What happens when, and why: `plan.md`. Words to post with it: `share-copy.txt`.

Everything in the picture is drawn by code: the files, the horn, the phone, the room. The screens on the phone are the real app, filmed picture by picture in an emulator. The music is made from nothing by `snd/music.py`. Files, names and sizes on screen are made up.

## Draw it again

Needs Node, Chrome, ffmpeg and Python with numpy and scipy. No graphics card: a full film takes about 25 minutes on two processor cores.

1. `mkdir art && cp ../../app/src/main/res/font/*.ttf art/`, `npm install`, then `node art.mjs` (pictures and file tiles into `out/`) and `node sim.mjs v`, `node sim.mjs h` (where every file falls).
2. The app's pictures go into `reel/`. They are not kept here (120 MB). `shoot/` makes them: `FilmTour.kt.txt` is a screen test that walks through the app, `run.sh` runs it on an emulator, `pack.py` packs the result.
3. `cd snd && python3 music.py v v.wav && python3 music.py h h.wav && ./master.sh`
4. `./all.sh "v h"` draws the scenes listed in `final/list-v.txt` and `final/list-h.txt`. A scene that is already there is kept, so to redo one, delete its file.
5. `final/join.sh v unicorn-film-upright` and `final/join.sh h unicorn-film-wide` join them and add the sound.

Look before you draw: `node shoot.mjs v 5.5,13.2` makes stills at those seconds, `node poster.mjs h poster.jpg` the picture people see before they press play.

`film.js` holds the timeline and the camera, `scenes.js` the phone, cards, cable and icon, `engine.js` the renderer (many exposures per picture, which gives real motion blur, depth and soft shadows).
