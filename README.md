# MyCaD

Professional 2D MEP CAD for Android tablets — AutoCAD-style drafting with HVAC, plumbing and
firefighting design tools to come. Offline-first.

**Get the APK:** open the latest run under the repo's *Actions* tab → artifact **MyCaD-APK**.
Every build is signed with the same key, so it installs over the previous version.

## Quick start

* Type commands in the command line (AutoCAD aliases work): `L` line, `PL` polyline, `C` circle,
  `A` 3-point arc, `REC` rectangle, `POL` polygon, `PO` point, `DT` text, `M` move, `CO` copy,
  `RO` rotate, `SC` scale, `MI` mirror, `E` erase, `DI` distance, `U` undo, `REDO`, `Z` zoom extents.
* Points: tap, or type `x,y` · `@dx,dy` · `@distance<angle`. After a first point, a plain number
  is a distance along the cursor direction. Space/Enter confirms, Enter on an empty line repeats
  the last command, Esc cancels.
* Two fingers pan and zoom. Drag right = window selection, drag left = crossing selection.
  While a command wants a point, drag one finger to aim with an offset cursor; lift to place it.
* Status bar toggles: GRID, SNAP, ORTHO, POLAR, OSNAP, LWT (also F7, F9, F8, F10, F3).
* File tab: save/open `.mycad` drawings, import/export DXF. Work is autosaved and recovered.

## Project layout

* `cad-core/` — pure-Java CAD engine (geometry, entities, layers, snapping, commands, undo, DXF,
  native format) with JUnit tests. Run `gradle :cad-core:test`.
* `app/` — the Android tablet app.
* `docs/ARCHITECTURE.md` — technical architecture, DWF/DWG licensing research, roadmap.
* `docs/STATUS.md` — honest feature status and test status.
