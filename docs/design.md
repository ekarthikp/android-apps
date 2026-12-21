# Unicorn 2.0: design

Audience: people who paid for a file manager because the free one lost their trust or wasted their time.
Primary job: find and handle a file fast, with no fear of losing it.

## The spec (Glass rulebook, linked by Karthik on 21 Dec 2026, adapted from web to Android)

- **Topology:** T8 "pro instrument". Home = one gauge, then shelves and an index. Files = a ledger. Tools = a list. No repeated card grids.
- **Surface:** neutral ladder (bg, panel, raised, top) tinted by the palette, one accent. No decorative gradients. The glass dock (blur plus a 1 dp rim, no shadow stack) is the only glass.
- **Type:** Gabarito for titles and numbers (line height 1.0, tracking -2%), Atkinson Hyperlegible Next for everything else, because file names are full of l/I/1 and O/0. Sizes and counts use tabular figures. No serif by default.
- **Geometry:** one radius family, scaled by the user's Corners slider. Rings of 1 dp, not shadows.
- **Cap:** at most one filled button per screen. At most four choices per group.
- **Cut first:** the navigation drawer, all-caps section labels, "A · B · C" meta strings, coloured top bars, confirm dialogs for things that can be undone.

## The one memorable thing

The horn. Every quantity in the app (storage used, copy progress, tidy progress) is a unicorn horn on its side that fills
ridge by ridge. On the storage gauge one ridge is a fixed amount of space, so the drawing is a real chart.

## What the psychology is for

| Principle | What the app does with it |
|---|---|
| Fitts's law | The dock, search and the main action sit in the bottom corner your thumb rests on. "One-hand side" mirrors them. |
| Hick's law | Simple by default. Terminal, hex, root access and app data appear when Power tools is on. |
| Recognition over recall | Just in, Continue, Places, folder colours and emoji: you see what you want instead of remembering its path. |
| Doherty threshold | Something always changes within 100 ms: lists render from the first result, search answers from the index first. |
| Decide late | Copy or move is chosen where you drop, not where you pick up. |
| Loss aversion | Delete, move, rename and copy can all be undone, from the message or days later from History. |
| Gain framing | Storage says how much is free, not how full it is. |
| Zeigarnik effect | Continue shows what you left open. Interrupted copies offer to resume. |
| Goal gradient | Swipe to tidy shows the pile shrinking and the space growing. |
| Peak-end rule | Tidying ends on what you gained, with one small celebration. |
| Ownership (IKEA effect) | Theme Studio, folder colours and the home layout are the user's own work. |
| Von Restorff | One accent-coloured action per screen; destructive ones are the only red. |
| Jakob's law | Long-press selects, swipe acts, breadcrumbs navigate. Nothing familiar was reinvented. |
| Tesler's law | The app carries the hard parts: free space, 4 GB limits, name rules and verification are checked before a copy starts. |

No streaks, no guilt, no fake urgency, no notifications asking people to come back.

## Motion

- Things come from where you touched. Screens open from the last touch point and close back to it.
- 100 to 300 ms, ease-out in, faster out. Nothing starts from scale 0.
- Frequency zero: selecting a row, switching tabs and typing in search never wait for an animation.
- Lively / Calm / Off in Settings; Android's "Remove animations" always wins.
