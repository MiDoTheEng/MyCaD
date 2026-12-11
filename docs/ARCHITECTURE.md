# MyCaD — Technical Architecture (Phase 1)

Professional 2D MEP CAD for Android tablets: AutoCAD-style drafting, AutoFLUID-inspired
HVAC / plumbing / firefighting automation, DXF and DWF/DWFx support. Offline-first.

This document records the decisions taken in Phase 1 and the reasons for them. Feature status
lives in [STATUS.md](STATUS.md) and is the single source of truth for "is it done?".

---

## 1. Requirements analysis — what is hard, and in what order

| Area | Difficulty | Why it matters for the order of work |
|---|---|---|
| Precise 2D geometry, snapping, commands, undo | Medium–high | Everything else (MEP objects, routing, DWF editing) sits on it. Built first. |
| Rendering large drawings smoothly on a tablet | High | Needs spatial culling now, GPU path later. |
| DXF compatibility | Medium | Open, documented format; the main exchange format with AutoCAD users. |
| DWF / DWFx | High, plus licensing risk | No maintained, permissively licensed SDK exists (see §5). |
| DWG | Blocked by licensing | Only realistic via ODA Drawings SDK (paid membership). |
| MEP object model + connectivity | High | Needs the CAD core to be stable first. |
| Auto-routing, validation, clash detection | High | Depends on MEP connectivity. |
| Engineering calculations | Medium, high responsibility | Must document formulas, units, assumptions; never claim code approval. |

## 2. Technology choices

### Language: Java (core) + Java (Android UI)

The brief asked to *evaluate* Kotlin + Jetpack Compose. Decision for now:

* **CAD core in plain Java 11, zero dependencies.** It compiles and runs its unit tests on any
  JVM, including the development sandbox and CI, without the Android SDK. This made it possible to
  run the full test suite before every push. Java 11 is fully supported by Android's toolchain.
* **Android UI in Java with classic Views and a custom `View` for the canvas.** The drawing canvas
  is a custom-drawn surface either way (Compose would host the same Canvas code); a View-based
  shell keeps the APK small, starts fast, and matches the build setup proven on the author's other
  apps. Panels are built in code, so there are no XML layout resources to drift out of sync.
* Kotlin/Compose can be introduced later for the panels without touching the core — the core has
  no UI dependency at all. This is an intentional seam, not a dead end.

### Rendering: Android Canvas (Skia, hardware accelerated) now → OpenGL ES later

* Canvas is GPU-accelerated on Android and is enough for drawings with tens of thousands of
  objects when combined with spatial culling (only entities in the visible box are drawn).
* World → screen transform is done **in double precision** before values are handed to Skia as
  floats. This avoids the classic float jitter with real project coordinates (e.g. 500 000 mm).
* Redraw is on demand only (no render loop) — important for battery life.
* Planned: an OpenGL ES 3 renderer with cached vertex buffers per layer for very large drawings
  and DWF sheets (Phase 9), behind the same view interface.

### Storage

* Native drawing format **`.mycad`**: versioned JSON, doubles written with round-trip precision,
  stable output (saving twice gives identical bytes). Unknown entity types from newer versions are
  reported on load, never silently dropped.
* Files live in the app's private storage (`files/drawings`); import/export of DXF uses the
  Storage Access Framework, so no storage permissions are needed.
* **Autosave and recovery:** 15 s after the last change and whenever the app goes to the
  background, every changed drawing is written to `files/drawings/.autosave/` together with a
  session list of open tabs. On the next start the tabs are restored and unsaved work is recovered.
  Writes are atomic (temp file + rename).
* SQLite is reserved for project-level data (component catalogues, standards tables, BOQ history)
  from Phase 5; drawing geometry stays in files so it can be versioned and shared.

### Build and delivery

* Gradle 8.9, Android Gradle Plugin 8.5.2, compileSdk 34, **minSdk 29 (Android 10)**.
* GitHub Actions builds on every push: runs the core test suite, builds the APK, uploads
  `MyCaD-APK` and the HTML test report as artifacts.
* The signing key is kept in the repo so each new APK installs over the previous one (personal
  project; a release key should replace it before any public distribution).

## 3. Module structure

```
MyCaD/
├── cad-core/            Pure Java, no Android — unit-tested on the JVM
│   ├── geom/            Vec2, BBox, Transform, Prim (segment / arc), Geom (intersections, …)
│   ├── model/           Entity + Entities (LINE, POLYLINE, CIRCLE, ARC, POINT, TEXT),
│   │                    Layer, Units, Drawing, GridIndex (spatial index)
│   ├── edit/            Edit (Add / Remove / Modify / LayerChange / Group), UndoManager
│   ├── snap/            SnapType, SnapSettings, SnapEngine (osnap, ortho, polar, grid)
│   ├── cmd/             CommandProcessor, Cmd, Commands (LINE … DIST), CoordInput
│   └── io/              ProjectFile (.mycad), Json, DxfReader, DxfWriter, Aci
└── app/                 Android shell
    ├── MainActivity     ribbon, tool palette, properties, layers, command line, status bar,
    │                    drawing tabs, files, DXF, autosave/recovery, keyboard shortcuts
    ├── CadView          drawing workspace: rendering, gestures, crosshair, snap markers
    ├── Doc              one open drawing (model + editor + file + view state)
    └── Ui               theme colours and widget factories
```

Planned modules (added in their phases, each depending on `cad-core`, never on the UI):

| Module | Phase | Responsibility |
|---|---|---|
| `dwf` | 4 | DWF/DWFx package reader, W2D and XPS FixedPage decoders, sheet model |
| `pdf` | 4 | PDF underlay (Android `PdfRenderer`) and PDF export |
| `mep-core` | 5 | MEP object model, connectors, systems, sizes, materials, catalogues |
| `mep-hvac`, `mep-plumbing`, `mep-fire` | 5–7 | Discipline objects, fittings, calculations |
| `mep-network` | 8 | Connectivity graph, auto-fittings, routing, validation, clash detection |
| `boq` | 8 | Quantities, schedules, CSV/PDF export |
| `assistant` | later | Natural-language → structured commands (optional, online) |

### Key design rules

1. **The UI never mutates the model directly.** Every change is an `Edit` performed through the
   `UndoManager`, so undo/redo is exact and entity ids are preserved.
2. **Commands are UI-independent.** `CommandProcessor` receives points, numbers, keywords and Enter;
   the canvas and the command line are just two input sources. The same path will be used by the
   AI assistant (which will propose an `Edit` for preview and confirmation before applying it).
3. **Geometry is double precision end to end.** Floats only exist at the last step of drawing.
4. **Unsupported data is reported, not dropped.** DXF import produces a compatibility report
   (imported counts, not-imported counts by type, notes).
5. **Engineering standards are data, not code.** Layer sets, duct/pipe catalogues, velocity
   limits, sprinkler spacing etc. will be loaded from editable templates (no single country hard-coded).

## 4. Interaction design (tablet-first CAD)

* Two fingers: pan and pinch-zoom. Mouse wheel zooms at the cursor; middle-drag pans.
* Tap: pick a point (while a command asks for one) or select / deselect an object.
* One-finger drag while idle: **window** selection (drag right, objects fully inside) or
  **crossing** selection (drag left, anything touched) — AutoCAD conventions.
* One-finger drag while a command asks for a point: an **offset aiming cursor** appears ~70 dp
  above the finger so the snap point is not hidden under it; the point is placed on lift.
  Stylus and mouse use no offset, and their hover shows the crosshair and snap markers live.
* Snap aperture is larger for fingers (26 dp) than for stylus/mouse (14 dp).
* Command line accepts AutoCAD aliases and coordinate syntax: `x,y`, `@dx,dy`, `@d<angle`,
  `d<angle`; a plain number after a base point is direct-distance entry along the cursor direction.
  Space or Enter confirms; Enter on an empty line repeats the last command; Esc cancels.
* Keyboard: Ctrl+Z / Ctrl+Y, Ctrl+S, Ctrl+O, Ctrl+N, Ctrl+A, Delete, F3 OSNAP, F7 GRID,
  F8 ORTHO, F9 SNAP, F10 POLAR; typing anywhere goes to the command line.

## 5. DWF / DWFx — research findings and plan

**Format facts**
* DWF 6 is a ZIP package: XML manifest/descriptor files plus per-sheet graphics streams. 2D sheets
  are mostly **W2D** (the binary "WHIP!" opcode stream); older files may use ASCII WHIP.
* DWFx is the same content packaged as an **OPC / XPS** document: each sheet has an XPS
  `FixedPage` (XAML-like XML with `Path` geometry, `Glyphs` text and images), so ordinary XPS
  viewers can show it. XPS is an open standard (ECMA-388).

**Libraries and licensing**
* **Autodesk DWF Toolkit** (C++): historically free to developers under Autodesk's own licence,
  Windows/Linux/Mac only, and Autodesk no longer distributes it. No official Android build. Using
  an old copy found elsewhere would be unlicensed → **not used**.
* **Open Design Alliance**: bundles a modified DWF Toolkit inside its SDKs; Android is a supported
  platform, but it requires a paid membership (Commercial from about US$3,000/year;
  non-commercial in-house use is cheaper). The same membership is the realistic path to **DWG**.
  → Option for later if the project goes commercial; not used now.
* **dwf-viewer** (open-source, JavaScript/WebGL) parses DWF 6, DWFx/XPS and W2D, but it is
  **AGPL-3.0**: embedding it would force MyCaD to be distributed under the AGPL. → Not embedded.
  It may be consulted as a behaviour reference only within what its licence allows; MyCaD's
  implementation will be written from the published format descriptions.
* Commercial imaging SDKs (e.g. LEADTOOLS) can load DWFx on some platforms, but not Android, and
  only as images/SVG.

**Decision** — write our own, clean-room, capability-aware DWF engine in a separate `dwf` module:

1. **DWFx first** (Phase 4a): unzip (OPC) → read `FixedPage` XML → convert `Path` data, strokes,
   fills and `Glyphs` to MyCaD entities on a reference layer set. Scale from the page/plot
   metadata. Most realistic route to *real vector* geometry.
2. **DWF 6 W2D** (Phase 4b): decode the core 2D opcodes (polylines, polygons, circles/ellipses,
   text, colour/layer/line-weight state). Unknown opcodes are counted and reported, not guessed.
3. Every imported sheet is classified per object as **A** native editable, **B** vector converted
   to CAD entities, **C** raster (embedded images, kept as an underlay), **D** unsupported /
   protected (shown in the report). The original file is always kept unchanged.
4. Viewing, measuring (calibrated to the sheet scale), markups and drawing new CAD geometry over
   the sheet work in all cases. Editing is offered only for classes A/B, and the UI says so.
5. All of this sits behind a `DrawingSource` interface so an ODA-based engine could replace it.

## 6. Engineering calculations policy

Every calculation (duct sizing, velocity, pressure loss, pipe sizing, sprinkler hydraulics) will:
state its formula and source, its units, every assumption (roughness, fitting coefficients, design
velocity limits, Hazen-Williams C, etc.), the standard/template selected, and its limitations.
Results are labelled **"for design assistance — verify against the governing code"**. Nothing is
presented as code-compliance approval.

## 7. Roadmap (realistic)

| Phase | Scope | Exit criteria |
|---|---|---|
| 1 ✔ | Requirements, research, architecture | This document |
| 2 ✔ (first cut) | Android project, professional shell, workspace, project storage, autosave | APK builds in CI, drawing works on tablet |
| 3 | CAD engine: OFFSET, TRIM, EXTEND, FILLET, CHAMFER, STRETCH, ARRAY, EXPLODE, JOIN, BREAK, ALIGN, MATCHPROP; ELLIPSE, SPLINE, HATCH, MTEXT, DIMENSIONS, LEADER, BLOCK/INSERT, groups; grips editing; linetypes; layouts | Tests for every command |
| 4 | DXF completeness (blocks, dims, hatch, R2000+ writer), DWFx viewer → W2D, PDF underlay/export | Real-world sample drawings |
| 5 | HVAC: duct objects, fittings, equipment library, smart duct drawing, sizing & calcs | Calc tests vs. hand calcs |
| 6 | Plumbing | idem |
| 7 | Firefighting | idem |
| 8 | MEP intelligence: connectivity graph, auto-fittings, routing, validation, clashes, BOQ | Network tests |
| 9 | Performance: GPU renderer, 100k+ entity drawings, memory | Benchmarks |
| 10 | Manual, test reports, known limitations, release build | — |

Sources: Autodesk DWF format pages and Navisworks DWF reader docs; UK National Archives PRONOM
entries for DWF 6 and DWFx; Open Design Alliance membership pricing pages; dwf-viewer package page.
