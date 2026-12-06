# Launcher icon

**Chosen: B2-1 "Minimal H", with bar heights falling exponentially** (each bar half as tall as the one before:
46, 23, 11.5), then a white typing cursor. Background `#101A33`, bars `#5CE1C6`, cursor `#FFFFFF`.
It is already in the app (`res/drawable/ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`,
color `ic_launcher_background`).

* `icon-concepts-b2-preview.png` / `icon-concepts-b2/preview.html` – the B2 versions side by side
  (round and rounded-square masks, large and small).
* `icon-concepts-b2/android/<concept>/` – ready-to-copy `ic_launcher_foreground.xml` and background color of
  each B2 version (the chosen one is `concept-b2-1-exponential`).
* `icon-concepts/` and `icon-concepts-preview.png` – the first round of four directions (A, B, C, D).

## Tuning the chosen icon

All numbers are in `icon-concepts-b2/android/concept-b2-1-exponential/ic_launcher_foreground.xml`; the
shapes are four rounded bars. To change the fall-off, bar thickness or colors, edit the `pathData`/`fillColor`
values (the drawing area is 108 x 108, keep everything inside the central 66 x 66 so no mask crops it),
then copy the file to `app/src/main/res/drawable/ic_launcher_foreground.xml`. For the one-color "themed icon"
copy it to `ic_launcher_monochrome.xml` and replace every `fillColor` with `#FF000000`.

To use another direction: copy that folder's `ic_launcher_foreground.xml` the same way and put the color from
its `ic_launcher_background_color.txt` into `app/src/main/res/values/colors.xml` as `ic_launcher_background`.
