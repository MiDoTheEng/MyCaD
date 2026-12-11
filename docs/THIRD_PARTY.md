# Third-party software

## GNU LibreDWG (DWG reading)

MyCaD bundles `dwg2dxf` from GNU LibreDWG 0.13.3 (https://www.gnu.org/software/libredwg/),
cross-compiled for Android by `scripts/build-libredwg-android.sh` and shipped as
`lib/<abi>/libdwg2dxf.so`. It runs in a separate process to convert DWG files to DXF on the device.

LibreDWG is licensed under the GNU General Public License v3 or later. Using MyCaD privately is
fine. If MyCaD is ever distributed to others (e.g. published on an app store or shared as an APK),
the distribution must comply with the GPL — in practice: MyCaD's source must be offered under a
GPL-compatible licence — or the DWG engine must be replaced with a commercially licensed one
(e.g. Open Design Alliance). The engine sits behind `DwgConverter`, so it can be swapped.
