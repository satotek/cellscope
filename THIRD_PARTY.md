CellScope uses the following third-party software and data.

## Map tiles
OpenFreeMap / OpenMapTiles / OpenStreetMap
  OpenFreeMap · © OpenMapTiles · © OpenStreetMap contributors
  Vector tiles: OpenFreeMap public instance (MIT) — https://openfreemap.org
  Terms of Service: https://openfreemap.org/tos/
  Schema: OpenMapTiles — https://www.openmaptiles.org/
  Data: Open Database License (ODbL) 1.0 — https://www.openstreetmap.org/copyright

## Carrier names
Mobile network codes (MCC/MNC) and brand names — Wikipedia
  © Wikipedia contributors · Creative Commons Attribution-ShareAlike 4.0
  https://creativecommons.org/licenses/by-sa/4.0/
  Sources:
    https://en.wikipedia.org/wiki/Mobile_network_codes_in_ITU_region_2xx_(Europe)
    https://en.wikipedia.org/wiki/Mobile_network_codes_in_ITU_region_3xx_(North_America)
    https://en.wikipedia.org/wiki/Mobile_network_codes_in_ITU_region_4xx_(Asia)
    https://en.wikipedia.org/wiki/Mobile_network_codes_in_ITU_region_5xx_(Oceania)
    https://en.wikipedia.org/wiki/Mobile_network_codes_in_ITU_region_6xx_(Africa)
    https://en.wikipedia.org/wiki/Mobile_network_codes_in_ITU_region_7xx_(South_America)
  Changes: tools/update_plmn.py extracts MCC, MNC, country and brand (the operator where no brand
  is listed) from those tables, drops codes not in operation and keeps one country per code. The
  result, app/src/main/assets/plmn.json, is distributed under CC BY-SA 4.0; the rest of CellScope
  stays under the MIT License.

## Libraries
The full list of libraries in the APK, with versions and licence texts, is generated at build
time from the dependency graph (AboutLibraries Gradle plugin) and shown in the app under
More → About → Open-source licenses. Most are Apache License 2.0; the others are:

MapLibre Android, MapLibre Android Gestures — BSD 2-Clause License
  app/src/main/assets/licenses/org.maplibre.gl_android-sdk/BSD-2-Clause.txt
  app/src/main/assets/licenses/org.maplibre.gl_maplibre-android-gestures/BSD-2-Clause.txt
MaterialKolor — MIT License (and Apache License 2.0)
  app/src/main/assets/licenses/com.materialkolor_material-color-utilities/MIT.txt
Public Suffix List (bundled in OkHttp) — Mozilla Public License 2.0
  https://publicsuffix.org/ · app/src/main/assets/licenses/MPL-2.0.txt

## Speed test
NDT7 protocol and default servers — Measurement Lab (M-Lab)
  https://www.measurementlab.net/
  Results sent to M-Lab are published as open data.

## Apache License 2.0
Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
