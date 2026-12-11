# MyCaD — Development Status

Status categories: **Tested** = implemented and covered by automated tests ·
**Impl.** = implemented, not fully tested (UI, needs device testing) · **Partial** ·
**Not yet** · **Blocked** (technical or licensing).

A button existing does not make a feature done. Ribbon tabs for future modules show a notice
instead of fake tools.

Last update: v0.6.0 — save as DWG (AutoCAD 2000 format), AutoCAD 2000 DXF writer.

## CAD engine (`cad-core`, 73 JUnit tests in total)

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
| MTEXT, ELLIPSE, SPLINE, HATCH, BLOCK, INSERT, RAY, XLINE | Not yet | |
| MOVE, COPY (multiple), ROTATE, SCALE, MIRROR (keep/erase source), ERASE | Tested | Pick-first and pick-after selection |
| TRIM (quick mode: all objects are cutting edges; lines, arcs, circles, polylines) | Tested | |
| EXTEND (lines, arcs, open polyline ends) | Tested | |
| OFFSET (lines, circles, arcs, polylines incl. closed, mitred corners) | Tested | Polyline arcs not supported (no bulges yet) |
| FILLET / CHAMFER (two lines; radius 0 = sharp corner) | Tested | Polylines/arcs: Not yet |
| BREAK (two points / closed curves), JOIN (lines + open polylines → polyline), EXPLODE (polyline, cloud, leader, dimension) | Tested | |
| STRETCH (crossing window), ARRAYRECT, ARRAYPOLAR | Tested | Arrays are not associative |
| DIMLINEAR (auto horizontal/vertical), DIMALIGNED, DIMRADIUS, DIMDIAMETER | Tested | Live value, text override with <>; dimension styles: Not yet; angular: Not yet |
| Grip editing (drag grips: line ends/mid, vertices, circle centre/radius, arc ends/radius/centre, dimension points) | Tested (core) / Impl. (UI) | |
| ALIGN, MATCHPROP, GROUP, ELLIPSE, SPLINE, HATCH, MTEXT, BLOCK/INSERT | Not yet | |
| DIST (distance, angle, ΔX/ΔY) | Tested | |
| AREA (points or object; mm² and m², perimeter) | Tested | |
| CALIBRATE (scale whole drawing from a known dimension) | Tested | |
| REVCLOUD (rectangular / polygonal), LEADER + comment text | Tested | Placed on red MARKUP layer |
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
| Save → Internal storage/Documents/MyCaD: `name.dxf` (for AutoCAD) + `name.mycad` | Impl. | Needs device testing |
| Open: saved drawings list + browse any DXF / DWF / DWFx / .mycad on the tablet; DWG detected and explained | Impl. | |
| Autosave + session recovery | Impl. | Needs device testing |
| DXF import (LINE, CIRCLE, ARC, LWPOLYLINE, POLYLINE 2D, POINT, TEXT, MTEXT→TEXT, layers, colours incl. true colour, lineweights, units) | Tested | With compatibility report |
| DXF import: polyline arc segments | Tested | Split into LINE + ARC (reported) |
| DXF import: linear/aligned/radius/diameter DIMENSION | Tested | Re-measured; default text size (styles not read) |
| DXF import: blocks/INSERT (rotation, scale, arrays, nesting, layer 0 + ByBlock), ATTRIB, MTEXT (multi-line), ELLIPSE, SPLINE (NURBS), SOLID/TRACE/3DFACE, HATCH, LEADER, mirrored (OCS) objects | Tested | Blocks are expanded (not kept as blocks); MTEXT → one TEXT per line; pattern hatches → boundary only |
| DXF import: XREF, MLINE, MULTILEADER, TOLERANCE, REGION/3DSOLID, RAY/XLINE, layouts (paper space), linetype patterns | Not yet | Counted in the report |
| DXF import: binary DXF | Not yet | Refused with a clear message |
| DXF export (R12 ASCII) | Tested | ACI colours only, no lineweights (R12 limits, reported) |
| DXF export R2000+ | Not yet | Phase 4 |
| DWFx (XPS FixedPage): paths, lines, exact arcs, Béziers (flattened), fills, text (Glyphs), canvases/transforms, resource dictionaries, multi-sheet | Tested (synthetic files) | Needs real-file testing. Clipping and gradients ignored; raster images counted, not shown |
| DWF 6 (zip + W2D): lines, polylines, circles, arcs, ellipses, fills, contour sets, colours, layers, text, plot transform, multi-sheet | Tested (synthetic files) | W2D text/font encoding for v6 is best-effort until checked on real files; unknown opcodes stop decoding with a report |
| Classic DWF (v0.x) uncompressed or zlib | Tested (synthetic) | No scale info → sized to 1000 mm, CALIBRATE |
| Classic DWF with WHIP LZ compression (e.g. AutoCAD R14/2000 files) | Blocked | Compression not publicly documented; clear message shown |
| Password-protected DWF | Blocked | Reported as protected |
| DWF raster images, 3D DWF | Not yet | Counted in the report |
| DWG open (R13 … 2018+) via bundled LibreDWG dwg2dxf, converted on the tablet, offline | Impl. | Converter verified on LibreDWG's sample DWGs (desktop build); Android binaries built in CI — **not yet run on the tablet**. GPL — see THIRD_PARTY.md |
| DWG save (AutoCAD 2000 format) via LibreDWG dxf2dwg, with MyCaD patch for TEXT rotation | Impl. | DXF→DWG→DXF round trip verified exact on 4 sample drawings (desktop); **not yet opened in real AutoCAD** and not yet run on the tablet. Blocks/dims/clouds are written as lines+text |
| DXF export in AutoCAD 2000 format (true colours, lineweights) | Tested | R12 writer kept for compatibility tests |
| PDF export (A4–A0, extents or view, white paper, plot-scale footer) | Impl. | Needs device testing |
| PDF import/underlay, SVG, PNG/JPG references | Not yet | |

## Android app

| Feature | Status | Notes |
|---|---|---|
| Dark professional shell: ribbon, tool palette, properties, layers, command line, status bar | Impl. | Text buttons; icon set not yet |
| Drawing tabs with ✕ close button; New / Open / Save always in the top bar (long-press Save = Save As) | Impl. | |
| Press-drag-lift drawing (stylus, finger, mouse); tap-tap still works | Impl. | Needs device feedback |
| Pan / pinch zoom, mouse wheel, middle-drag pan, right-click Enter | Impl. | |
| Hover crosshair for stylus/mouse; no snap while picking objects (TRIM, OFFSET …) | Impl. | Offset finger cursor removed in favour of drag-to-draw |
| Snap markers + labels, polar/ortho tracking line | Impl. | |
| Selection highlight + draggable grips with snapping | Impl. | |
| Properties panel (layer, colour, geometry, editable radius / text) | Impl. | |
| Layer manager (+ starter MEP layer set) | Impl. | |
| Keyboard shortcuts | Impl. | |
| Drawn icons beside tool names (palette, ribbon, top bar) | Impl. | |
| Drawing commands repeat until Stop / Esc; typing another command switches | Tested (core) | |
| Compact layout for small tablets: full screen, slide-over layers/properties, icon-only palette, ribbon that opens over the drawing, one-line command history | Impl. | |
| Light theme, customizable toolbar | Not yet | |
| Layout space, xrefs | Not yet | |

## MEP modules

| Module | Status |
|---|---|
| HVAC (Phase 5), Plumbing (Phase 6), Firefighting (Phase 7) | Not yet |
| MEP intelligence: connections, auto-fittings, routing, validation, clashes (Phase 8) | Not yet |
| BOQ / schedules (Phase 8) | Not yet |
| AI assistant | Not yet |

## Tests executed

* `cad-core`: 73 JUnit tests — geometry, snapping, commands, undo/redo, spatial index, layers,
  units, native format, DXF read/write, DWF 6 / DWFx / classic DWF import (synthetic files built
  from the published formats), review commands. All passing locally (JDK) and in GitHub Actions.
* Real-file check: the user's `a-rcp1.dwf` (DWF V00.24, WHIP LZ compressed) is correctly detected
  and reported as unsupported legacy compression. **No real DWF 6 / DWFx file tested yet.**
* Android UI: compiled in CI; **not yet tested on a device** — needs a first run on the MatePad.
