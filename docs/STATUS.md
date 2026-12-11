# MyCaD — Development Status

Status categories: **Tested** = implemented and covered by automated tests ·
**Impl.** = implemented, not fully tested (UI, needs device testing) · **Partial** ·
**Not yet** · **Blocked** (technical or licensing).

A button existing does not make a feature done. Ribbon tabs for future modules show a notice
instead of fake tools.

Last update: Phase 1 + first cut of Phase 2/3 (v0.1.0).

## CAD engine (`cad-core`, 43 JUnit tests)

| Feature | Status | Notes |
|---|---|---|
| LINE (chain, Close, Undo) | Tested | |
| POLYLINE (straight segments, Close, Undo) | Tested | Arc segments (bulges): Not yet |
| CIRCLE (radius / Diameter) | Tested | |
| ARC (3 points) | Tested | Other ARC methods: Not yet |
| RECTANGLE | Tested | |
| POLYGON (inscribed, by radius or point) | Tested | Circumscribed: Not yet |
| POINT | Impl. | |
| TEXT (single line, height, rotation) | Tested | Fonts/styles: Not yet |
| MTEXT, ELLIPSE, SPLINE, HATCH, DIMENSION, LEADER, BLOCK, INSERT, RAY, XLINE | Not yet | Phase 3 |
| MOVE, COPY (multiple), ROTATE, SCALE, MIRROR (keep/erase source), ERASE | Tested | Pick-first and pick-after selection |
| STRETCH, TRIM, EXTEND, OFFSET, FILLET, CHAMFER, ARRAY, EXPLODE, JOIN, BREAK, ALIGN, MATCHPROP, GROUP | Not yet | Phase 3 |
| DIST (distance, angle, ΔX/ΔY) | Tested | AREA command: Not yet (area shown in properties) |
| Undo / redo (all edits, ids preserved) | Tested | 500 steps |
| Snaps: endpoint, midpoint, center, intersection, perpendicular, tangent, nearest, quadrant, insertion | Tested | |
| Ortho, polar tracking (configurable increment), grid snap | Tested | |
| Coordinate input: absolute, relative, polar, direct distance | Tested | |
| Window / crossing selection, tap select, select all | Tested | |
| Layers: colour, visibility, lock, lineweight, transparency, current layer | Tested (model) / Impl. (UI) | Linetype patterns not drawn yet |
| Units: mm, m, in, ft | Tested | Changing units does not rescale (by design, stated in UI) |
| Spatial index | Tested | Verified against brute force on 5 000 objects |
| Large-coordinate precision | Tested | 0.1 mm at 2 700 000 mm |

## Files

| Feature | Status | Notes |
|---|---|---|
| Native `.mycad` save/open (bit-exact round trip) | Tested | |
| Autosave + session recovery | Impl. | Needs device testing |
| DXF import (LINE, CIRCLE, ARC, LWPOLYLINE, POLYLINE 2D, POINT, TEXT, MTEXT→TEXT, layers, colours incl. true colour, lineweights, units) | Tested | With compatibility report |
| DXF import: polyline arc segments | Tested | Split into LINE + ARC (reported) |
| DXF import: INSERT/blocks, DIMENSION, HATCH, SPLINE, ELLIPSE, LEADER … | Not yet | Counted in the report, never silently lost |
| DXF import: binary DXF | Not yet | Refused with a clear message |
| DXF export (R12 ASCII) | Tested | ACI colours only, no lineweights (R12 limits, reported) |
| DXF export R2000+ | Not yet | Phase 4 |
| DWF / DWFx | Not yet | Phase 4 — see ARCHITECTURE.md §5 |
| DWG | Blocked | Needs a licensed SDK (ODA) |
| PDF, SVG, PNG/JPG references | Not yet | Phase 4 |

## Android app

| Feature | Status | Notes |
|---|---|---|
| Dark professional shell: ribbon, tool palette, properties, layers, command line, status bar | Impl. | Text buttons; icon set not yet |
| Drawing tabs (multiple drawings) | Impl. | Long-press a tab to close |
| Pan / pinch zoom, mouse wheel, middle-drag pan, right-click Enter | Impl. | |
| Offset aiming cursor for fingers, hover crosshair for stylus/mouse | Impl. | |
| Snap markers + labels, polar/ortho tracking line | Impl. | |
| Selection highlight + grips (display) | Impl. | Grip editing: Not yet |
| Properties panel (layer, colour, geometry, editable radius / text) | Impl. | |
| Layer manager (+ starter MEP layer set) | Impl. | |
| Keyboard shortcuts | Impl. | |
| Light theme, resizable panels, customizable toolbar | Not yet | Panels can be hidden from View tab |
| Layout space, xrefs | Not yet | |

## MEP modules

| Module | Status |
|---|---|
| HVAC (Phase 5), Plumbing (Phase 6), Firefighting (Phase 7) | Not yet |
| MEP intelligence: connections, auto-fittings, routing, validation, clashes (Phase 8) | Not yet |
| BOQ / schedules (Phase 8) | Not yet |
| AI assistant | Not yet |

## Tests executed

* `cad-core`: 43 JUnit tests — geometry, snapping, commands, undo/redo, spatial index, layers,
  units, native format, DXF read/write. All passing locally (JDK) and in GitHub Actions.
* Android UI: compiled in CI; **not yet tested on a device** — needs a first run on the MatePad.
