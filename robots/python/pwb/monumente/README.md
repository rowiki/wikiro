# monumente — Romanian historic monuments bots

A collection of Pywikibot scripts used on the Romanian Wikipedia
(`ro.wikipedia.org`), Wikimedia Commons, Wikidata and OpenStreetMap to build and
maintain the **Lista Monumentelor Istorice** (LMI, the national register of
historic monuments) and its satellite data: list pages, monument articles,
Commons images and categories, RAN codes, coordinates and Wikidata statements.

The design is generic: a "database" is any wiki list built from a **header
template**, a **row template** and a **footer template**, with a **unique ID
field**. The shipped configurations cover:

| Database | ID | Meaning |
| --- | --- | --- |
| `lmi` | `AB-I-s-A-00001` | Romanian historic monuments (LMI) |
| `ran` | `34529.01` | Repertoriul Arheologic Național (RAN) |
| `wlemd` | `MD-…` | Wiki Loves Earth Moldova natural monuments |
| `natura2000` | `ROSCI…` / `ROSPA…` | Natura 2000 protected sites |
| `cfr` | station name | Romanian railway stations |

An LMI code encodes county, nature (`I` archaeology, `II` architecture,
`III` public monuments, `IV` memorials), type (`s` site, `m` monument,
`a` ensemble), importance (`A` national, `B` local) and a sequence number, e.g.
`AB-I-s-A-00001`; sub-monuments append `.01`, `.02`, …. Wikidata uses
[P1770](https://www.wikidata.org/wiki/Property:P1770) for LMI and
[P2845](https://www.wikidata.org/wiki/Property:P2845) for RAN.

## Contents

| Script | What it does | Runtime |
| --- | --- | --- |
| [`__init__.py`](#shared-configuration-__init__py) | Shared per-language/per-database configuration, `Quality` and `Changes` constants, image blacklists. | Python 3 |
| [`update_database.py`](#update_databasepy) | Parses the monument list pages into `<lang>_<db>_db.json`. | Python 3 |
| [`parse_monument_article.py`](#parse_monument_articlepy) | Parses monument articles, files and categories into `*_pages.json`. | Python 3 |
| [`corroborate_monument_data.py`](#corroborate_monument_datapy) | Cross-checks list/article/Commons/RAN/Wikidata data and applies fixes to the lists. | Python 3 |
| [`monumente.sh`](#monumentesh) | Old shell wrapper that runs the main pipeline. | Shell (legacy) |
| [`add_template_to_images.py`](#add_template_to_imagespy) | Adds `{{Monument istoric}}` to images used in the lists. | Python 3 (old Pywikibot API) |
| [`check_list.py`](#check_listpy) | Counts monuments per list and compares two databases. | Python 3 (old Pywikibot API) |
| [`cleanup_code.py`](#cleanup_codepy) | Removes spaces/formatting errors from LMI codes in lists and files. | Python 2 (legacy) |
| [`create_articles.py`](#create_articlespy) | Creates new monument articles from the database and external data. | Python 2 (legacy) |
| [`create_shortcuts.py`](#create_shortcutspy) | Creates `Cod:LMI:<code>` redirects on ro.wikipedia. | Python 3 |
| [`ran_shortcuts.py`](#ran_shortcutspy) | Creates `Cod:RAN:RO:<code>` redirects on ro.wikipedia. | Python 3 |
| [`thread_lmi_shortcuts.py`](#thread_lmi_shortcutspy) | Threaded variant of the `Cod:LMI:` redirect creator. | Python 2 (legacy) |
| [`error_remove.py`](#error_removepy) | Applies a large table of regex fixes to monument lists. | Python 2 (legacy) |
| [`lmi_split_list.py`](#lmi_split_listpy) | Splits a county list into per-initial-letter subpages. | Python 2 (legacy) |
| [`merge_database.py`](#merge_databasepy) | Merges the 2015 LMI update into the existing database. | Python 2 (legacy) |
| [`json2sql.py`](#json2sqlpy) | Converts `lmi_db.json` to MySQL `INSERT` statements. | Python 2 (legacy) |
| [`json2txt.py`](#json2txtpy) | Writes a plain list of images for download. | Python 3 (old Pywikibot API) |
| [`stats.py`](#statspy) | Prints image/coordinate/article coverage statistics as wikitext. | Python 3 |
| [`fill_wikidata_info.py`](#fill_wikidata_infopy) | Pushes LMI/RAN/Commons/coordinates data to Wikidata. | Python 3 |
| [`gather_author_data.py`](#gather_author_datapy) | Collects creators/death years from `{{autorCodLMI}}` pages. | Python 3 |
| [`europeana_search.py`](#europeana_searchpy) | Queries the Europeana API for monument descriptions. | Python 3 |
| [`postcards.py`](#postcardspy) | Scrapes CIMEC postcards and (optionally) uploads them to ro.wikipedia. | Python 3 |
| [`mapillary.py`](#mapillarypy) | Finds Mapillary images near monuments without a picture. | Python 3 |
| [`opencv_detect_monument_signs.py`](#opencv_detect_monument_signspy) | Detects the monument sign in photos with OpenCV. | Python 2 (legacy) |
| [`search_monument_address.py`](#search_monument_addresspy) | Geocodes Bucharest addresses through Overpass/OSM. | Python 2 (legacy) |
| [`search_monument_articles.py`](#search_monument_articlespy) | Finds pages that contain an LMI code but no monument template. | Python 3 (old Pywikibot API) |
| [`wiki2siruta.py`](#wiki2sirutapy) | Cross-checks article localities against SIRUTA/RAN names. | Python 2 (legacy) |
| [`ran_create_list.py`](#ran_create_listpy) | Builds the RAN list pages from the CIMEC CSV export. | Python 2 (legacy) |
| [`deprecated_add_ran_to_lmi.py`](#deprecated_add_ran_to_lmipy) | Superseded: added RAN codes to the LMI list. | Python 2 (legacy) |
| [`deprecated_europeana_image_list.py`](#deprecated_europeana_image_listpy) | Superseded: exported Commons image metadata for Europeana. | Python 3 (old API, deprecated) |

> **Legacy scripts.** Files marked *Python 2 (legacy)* use `print` statements,
> `<>`, `unicode()`, `urllib2`, `raw_input`, `cmp=` sorting and/or the old
> `wikipedia` module; they need porting before they run on current Pywikibot.
> Files marked *old Pywikibot API* are syntactically Python 3 but call removed
> APIs (`pywikibot.getSite()`, `pywikibot.handleArgs()`,
> `page.get_file_history()`, `textlib.removeDisabledParts`), so they also need
> small updates.

## Shared configuration (`__init__.py`)

`__init__.py` is not a bot. It defines the objects imported by the other
scripts:

- **`config`** — keyed by language (`ro`, `commons`), then by database
  (`lmi`, `ran`, `wlemd`, `natura2000`, `cfr`). Each database entry defines
  `project`, `lang`, the namespaces to scan, `pagePrefix` (which list pages to
  accept), `codeRegexp`/`templateRegexpCompiled`, the `headerTemplate`,
  `rowTemplate` and `footerTemplate`, the ordered `fields` map, `idField`,
  `keepEmptyFields`, and `geolimits` for coordinate validation.
- **`config['wikidata']`** — maps `lmi → P1770` and `ran → P2845`.
- **`config[...]['infoboxes']`** — for each known monument infobox, the fields
  that can hold the author, the image and the code for each database (e.g.
  `Infocaseta Monument`, `Clădire Istorică`, `Infocaseta Biserică din lemn`,
  `Infocaseta Arie protejată`, `Castru`, `Exponat etnografic`).
- **`config['ro']['qualityTemplates']`** and
  **`config['commons']['qualityTemplates']`** — templates that mark featured /
  quality articles or images.
- **`config['commons']['validOccupations']`** — occupation names that separate
  the *monument* creator from the *photographer* in `{{Creator}}` pages.
- **`Quality`** — numeric quality/suitability scores (`unfree = -100`,
  `multi_codes_in_box = -50`, `multi_codes_in_page = -25`, `unknown = 0`,
  `normal = 10`, `article = 25`, `featured = 100`).
- **`Changes`** — bit flags (`article`, `coord`, `image`, `creator`,
  `commons`, `other`, `wikidata`, `all`) used by `corroborate` to decide which
  fields a run may update.
- **Image filters** — `lmi_blacklist` (details, plaques, interiors, logos,
  inscriptions, frescoes, coats of arms), `plan_w` / `plan_b` (plan-like
  images), `video` (`.webm`, `.ogv`), and `natura2000_blacklist`.
- **`filterOne(contents, countryconfig)`** — a hook for per-database cleanup of
  a parsed row; currently returns the row unchanged.

## Prerequisites

- **Pywikibot** from this repository (`pwb.py` at the root) with a working
  `user-config.py` and bot credentials for ro.wikipedia, Commons and Wikidata.
- **Python 3** for the modern scripts; **Python 2** for the legacy scripts
  listed above.
- **[`sirutalib`](https://github.com/strainu/SIRUTA)** — external package used
  by `json2sql.py`, `ran_create_list.py` and `wiki2siruta.py`
  (`SirutaDatabase`, `get_type`, `get_sup_code`, `get_name`, …). It is not
  vendored here.
- **Python packages:** `requests` (Europeana, Mapillary, postcards),
  `beautifulsoup4` (`postcards.py`), and `opencv-python` + `numpy` +
  `matplotlib` (`opencv_detect_monument_signs.py`, optional).
- **A Mapillary API key** in `wikiro/robots/python/otherconfig.py` as
  `mapillary = {'key': '…'}` for `mapillary.py`.
- **Optional:** an OSM/Overpass endpoint for `search_monument_address.py`.

## Running

Run bots through `pwb.py` from the repository root:

```bash
python pwb.py wikiro/robots/python/pwb/monumente/update_database -db:lmi
python pwb.py wikiro/robots/python/pwb/monumente/parse_monument_article -db:lmi -parse:normal
python pwb.py wikiro/robots/python/pwb/monumente/corroborate_monument_data -db:lmi -updateCoord
```

Several scripts do `sys.path.append("wikiro/robots/python/pwb")` or `".."`, so
they expect the repository root as the working directory. They also open their
JSON/CSV inputs **relative to the current working directory**, not to this
folder. The bundled snapshots live in `wikiro/data/monumente/`; copy or link
them into the working directory before running the bots.

`parse_monument_article.py` accepts `-lang:` / `-family:` to pick the wiki and
the matching configuration (e.g. `-lang:commons -family:commons` to parse
Commons files and categories).

## Main pipeline

The three core scripts form a loop:

1. **`update_database.py`** reads the wiki list pages and writes
   `<lang>_<db>_db.json` (e.g. `ro_lmi_db.json`).
2. **`parse_monument_article.py`** reads articles, files and categories and
   writes `<lang>_<db>_pages.json` / `<lang>_<db>_<namespace>_pages.json`.
3. **`corroborate_monument_data.py`** combines both outputs with Commons, RAN,
   Wikidata and optional external data, then proposes or applies edits to the
   list pages.

`monumente.sh` is the historical wrapper for this loop.

### `update_database.py`

Reads every page that transcludes the configured row template, filters it by
`pagePrefix`, and extracts one dictionary per row using the configured
`fields`. Unknown fields are logged and ignored. The result is written to
`_".join([lang, dbname, "db.json"])`, e.g. `ro_lmi_db.json`.

For `lmi` it also rebuilds the **"Lista monumentelor după județ"** table on
`Lista monumentelor istorice din România`, with per-county counts and coats of
arms.

Options: `-db:<name>` (default: all databases that have a `pagePrefix`).

### `parse_monument_article.py`

Parses articles and files that use the configured code templates, extracts the
monument code, coordinates (page coordinates, GeoHack links or Wikidata
`P625`), image (infobox, Wikidata `P18` or the first linked image), creator(s),
quality and last-edit timestamp, and writes:

```
<lang>_<db>_pages.json                 # namespace 0
<lang>_<db>_<namespace>_pages.json     # e.g. ro_lmi_Fișier_pages.json
```

The output shape is `dict{code: list[{name, project, code, lat, long, quality,
lastedit, author, image, description, …}]}`.

Options:

- `-db:<name>` — database to parse (default `lmi`).
- `-parse:quick|normal|full` — `quick` reuses cached pages and only parses new
  ones; `normal` (default) also re-parses pages edited since the last run;
  `full` re-parses everything. (`extended` is described in the docstring but is
  not mapped in `parse_arguments()`.)
- `-incremental` — write a temporary file after every page.
- `-nopreload` — fetch pages on demand instead of preloading (implied by
  `-parse:quick`).
- `-ns:0,6,…` — override the configured namespaces.

The parser also logs anomalies to `<lang>_<db>_pages.err.log` (wrong/multiple
codes, invalid coordinates, missing templates).

### `corroborate_monument_data.py`

The reconciliation engine. For each monument in the database it gathers data
from the parsed ro.wikipedia pages, Commons files/categories, optional RAN data
and an optional import file, then may update the list row:

- **Article link** (`Denumire`) when a matching article exists.
- **Creators** (`Creatori`) from the article, author pages, Commons file
  metadata or imported data, plus a computed `Copyright` (last creator death
  year) used to decide whether images are free.
- **Image / Plan / Video** — chooses the best candidate by quality score and
  image blacklist/whitelist, preferring the article image, then RAN, then
  Commons.
- **Commons category** (`Commons`) from Commons categories or RAN.
- **Coordinates** (`Lat`/`Lon`, `OsmLat`/`OsmLon`, RAN) validated against
  `geolimits` and a `0.001°` variance rule; conflicts are logged.
- **RAN codes** (`CodRan`) with `-addRan`.
- **New monuments** — `-checkNew` writes `<db>_monumente_noi.wiki`.

Options: `-db:`, `-code:<prefix>`, `-county:<XX>`,
`-import:<file.json|file.csv>`, `-addRan`, `-force`, `-aggresive`,
`-checkNew`, `-updateArticle`, `-updateImage`, `-updateCoord`,
`-updateCreator`, `-updateCommons`. With no `-update*` flag every change type
is enabled. **This script edits live list pages and asks for confirmation per
change**, so review its diffs and run it under supervision.

## Maintenance and list scripts

### `add_template_to_images.py`

Adds `{{Monument istoric|<code>}}` to images used by a monument list but
missing the template. It can work from the database, a Commons category, or a
ro.wikipedia article. It skips logos/coats of arms and validates the code
already present. Options: `-cat:<Commons category>`, `-pg:<ro.wikipedia
article>`.

### `check_list.py`

Counts `{{ElementLMI}}` transclusions per page and writes `counts.log`. The
commented-out entry point `compareLists()` compares two JSON databases and
reports codes missing from the second.

### `cleanup_code.py`

Legacy Python 2 bot that removes whitespace (and stray `azi`/`fost`/quote/
parenthesis text) from the `Cod` field of `{{ElementLMI}}` rows and from
`{{Monument istoric}}` on Commons.

### `create_shortcuts.py`

Reads `ro_lmi_db.json` and `ro_lmi_pages.json` and creates two families of
redirects:

- `Cod:LMI:<code>` → the list page anchor.
- `Cod:LMI:<code>/articol` → the monument article, when one exists.

See [[ro:Wikipedia:Coduri]] for the `Cod:` namespace convention.

### `ran_shortcuts.py`

Same idea for archaeology: reads `ro_ran_db.json` and creates
`Cod:RAN:RO:<code>` redirects to the RAN list anchor.

### `thread_lmi_shortcuts.py`

Legacy threaded version of `create_shortcuts.py` (reads `lmi_db.json` and
`ro_pages.json`, up to 1000 worker threads). Kept for reference; the
non-threaded script is safer.

### `error_remove.py`

Legacy Python 2 bot that applies a large dictionary of Romanian spelling and
formatting regexes (`mistakes`, `minormistakes`, `improvements`) to every page
transcluding `Format:ElementLMI`. It prompts before each change and protects
`<ref>` content. The header warns: **do not use unless you are comfortable with
regular expressions.**

### `lmi_split_list.py`

Splits one county's list into a main index and per-initial-letter subpages
(`Lista monumentelor istorice din județul X - A`, …). The county is hard-coded
to `Argeș` in `main()`, and the script uses Python 2 `cmp=` sorting.

### `merge_database.py`

Merges the 2015 LMI revision (`ro_lmi2015_db.json`) into the existing
`ro_lmi_db.json`. It can emit `declassified_LMI2015.wiki.txt` and
`new_LMI2015.wiki.txt`, uploads new rows to the correct list, and records
per-field merge decisions in `merge_skip.json`.

### `json2sql.py`

Legacy Python 2 exporter that turns `lmi_db.json` into `insert.sql` for a
MySQL `monumente` table, resolving the locality to a SIRUTA code with
`sirutalib` and fetching image URLs from the Commons API. Also writes rows for
an `imagini` table.

### `json2txt.py`

Reads a parsed pages file and writes a newline-separated list of file names for
bulk download. Configurations: `-cfg:lmiro` → `rofiles.txt` from
`ro_lmi_Fișier_pages.json`; `-cfg:lmicommons` → `monumentfiles.txt` from
`commons_lmi_File_pages.json`; `-cfg:default` → `downloadlist.txt`.

### `stats.py`

Reads the LMI database plus the parsed Commons/ro.wikipedia pages and prints
wikitext statistics: total images, share of monuments with images, plans,
coordinates, creators and articles, breakdowns by nature/type/interest/county,
and a comparison with monumenteromania.ro.

## Data gathering and matching

### `fill_wikidata_info.py`

Pushes monument data to Wikidata for every page transcluding
`Format:codLMI`. The `MonumentsData` worker uses the shared `robot_romania`
framework and adds, when missing:

| Field | Property |
| --- | --- |
| `Cod`, `FostCod` | `P1770` (LMI code) |
| `Localitate` | `P276` (location) |
| `OsmCoord` | `P625` (coordinates) |
| `Imagine` / `Plan` | `P18` / `P3311` (image / plan) |
| `Commons` | `P373` (Commons category) |
| `Monument` | `P1435` (heritage designation) |
| `Țară` | `P17` (country, filled only by `invalidArea`) |

The `config` also maps `CodRan → P2845`, `UAT → P131` and `Coord → P625`, but
those keys are not part of the default `updateWikidata()` field list. The bot
reads `ro_lmi_db.json` and asks for confirmation per statement unless the user
chooses "Always".

### `gather_author_data.py`

Scans pages that transclude `{{autorCodLMI}}`, extracts the monument codes and
the author page, looks up the author's death year (`P570`) on Wikidata, and
writes `ro_lmi_authors.json`. Options: `-lang:`, `-family`, `-db`.

### `europeana_search.py`

Client for the Europeana Search API (`EuropeanaInterface`). The `__main__`
block searches for "România", filters records that contain an LMI code, reads
each item's metadata and writes descriptions to `europeana_monuments.json`.
Requires a Europeana API key (hard-coded by default) and `requests`.

### `postcards.py`

Scrapes `cartipostale.cimec.ro`, parses postcard metadata (title, LMI code,
author, date, coordinates, copyright), and either:

- `data_gathering_main()` — writes `postcards_lmi.json` with coordinates and
  creators for each LMI code (the default entry point), or
- `file_upload_main()` — uploads public-domain postcards to ro.wikipedia with
  `{{Informații}}`, `{{Location}}`, `{{DP-ro-1956}}` and the CIMEC category.

It reads `ro_lmi_db.json` and uses `requests` + `BeautifulSoup`.

### `mapillary.py`

For every monument without an `Imagine`, queries the Mapillary API around its
coordinates (or OSM coordinates) and writes candidate image URLs to
`mapillary_data.json`. Reads `ro_lmi_db.json`; needs
`otherconfig.mapillary['key']`.

### `opencv_detect_monument_signs.py`

Legacy computer-vision experiment: template-matches the monument sign image
against a local directory of photos and adds
`[[Category:Historic monument signs in Romania]]` to matching Commons files.
The directory paths are hard-coded (`/mnt/files/...`), so it needs adapting
before use.

### `search_monument_address.py`

Legacy Bucharest-specific geocoder. Parses `ro_lmi_db.json` addresses such as
`Str. … nr. … sector …`, queries Overpass for matching `addr:*` nodes in the
`București` polygon, and appends `code,lat,lon,osm_id` to
`bucharest3_addresses.csv`.

### `search_monument_articles.py`

Scans all ro.wikipedia pages and logs pages that contain an LMI code but none of
the expected templates (`{{autorCodLMI}}`, `{{codLMI}}`,
`{{Infocaseta Monument}}`, `{{Infocaseta Biserică din lemn}}`) to
`search.err.log`. Useful for finding articles that should be linked from the
lists.

### `wiki2siruta.py`

Cross-checks the locality in each LMI row against the SIRUTA/RAN names in
`siruta_wikipedia.csv` and reports mismatches (with diacritics and hyphen
normalisation). Reads `lmi_db.json`; legacy Python 2.

### `ran_create_list.py`

Builds the RAN list pages from the pipe-delimited CIMEC export `ran_2014.csv`.
It creates county indexes and per-letter subpages with `{{ElementRAN}}` rows,
writes `ran_db.json`, and adds a copyright note to the talk pages
(CC-BY-SA-3.0-RO, © INP/CIMEC). Reads `lmi_db.json` for cross-references and
uses `sirutalib`.

## Deprecated scripts

### `deprecated_add_ran_to_lmi.py`

Superseded by `corroborate_monument_data.py -addRan`. It read `lmi_db.json` and
`ran_lmi.csv`, normalised RAN→LMI mappings, and added `CodRan` fields to list
rows.

### `deprecated_europeana_image_list.py`

Superseded throw-away code that exported Commons image metadata (code, name,
URLs, licence, author, date, descriptions, coordinates, quality) to
`europeana_images.csv` for a CIMEC/Europeana upload.

## Data files

The bundled snapshots in `wikiro/data/monumente/` (and `date_externe/`) are:

| File | Contents |
| --- | --- |
| `ro_lmi_db.json` | Main LMI database produced by `update_database.py` (~30k rows in the snapshot). |
| `ro_lmi_pages.json` | Parsed ro.wikipedia articles (`parse_monument_article.py`, namespace 0). |
| `ro_lmi_Fișier_pages.json` | Parsed ro.wikipedia file pages (namespace 6). |
| `commons_lmi_File_pages.json` | Parsed Commons file pages for LMI codes. |
| `commons_lmi_Category_pages.json` | Parsed Commons categories for LMI codes. |
| `ro_lmi_authors.json` | Creators and death years from `gather_author_data.py`. |
| `ro_ran_db.json` | RAN database (`ran_create_list.py`). |
| `ro_ran_pages.json`, `ro_ran_Fișier_pages.json` | Parsed ro.wikipedia RAN pages. |
| `commons_ran_File_pages.json`, `commons_ran_Category_pages.json` | Parsed Commons RAN pages. |
| `ran_2014.csv` | CIMEC RAN export (pipe-delimited) used by `ran_create_list.py`. |
| `ran_full.csv`, `ran_lmi.csv` | RAN↔LMI mapping tables. |
| `other_monument_data.json` / `.csv` | Extra coordinates/creators used with `-import:`. |
| `date_externe/lacase_cimec_descriere.csv` | CIMEC descriptions of churches, keyed by LMI code. |
| `date_externe/muzeu_cimec_descriere.csv` | CIMEC descriptions of museums, keyed by LMI code. |
| `date_externe/export_monumente_uitate.csv` | "Forgotten monuments" external data. |
| `date_externe/muzee_lmi_coord.csv` | Museum coordinates keyed by LMI code. |
| `date_externe/outp-lacase-2014-02-20.csv` | Older church-description export. |

Other inputs/outputs are written next to the working directory:
`europeana_monuments.json`, `europeana_search_<term>.json`,
`mapillary_data.json`, `postcards_lmi.json`, `insert.sql`,
`declassified_LMI2015.wiki.txt`, `new_LMI2015.wiki.txt`, `merge_skip.json`,
`counts.log`, `pages.err.log`, `<lang>_<db>_link.err.log`, and
`<db>_monumente_noi.wiki`.

## Related code

- `wikiro/robots/python/pwb/strainu_functions.py` — template/link parsing,
  Romanian capitalisation, coordinate helpers (`extractLink`, `stripLink`,
  `tl2Dict`, `extractTemplate`, `linkedImages`, `stripNamespace`, `hasSec`, …).
- `wikiro/robots/python/pwb/csvUtils.py` — `csvToJson`, used by
  `corroborate_monument_data.py` and `create_articles.py`.
- `wikiro/robots/python/pwb/wikidata/robot_romania.py` — `WorkItem`,
  `ItemUtils` and `WikidataBot`, used by `fill_wikidata_info.py`.
- `wikiro/robots/python/geo/overpass.py` — Overpass client used by
  `search_monument_address.py`; the same folder also contains newer Mapillary
  helpers.
- `wikiro/robots/python/otherconfig.py` — Mapillary API key configuration.
- `wikiro/data/monumente/` — data snapshots described above.

## License

`__init__.py` is **GPLv2** (© Strainu, 2012–2019); `fill_wikidata_info.py` is
**MIT** (© Strainu, 2016). Other scripts carry their own headers and are
generally distributed under the same terms as the rest of `wikiro`. RAN data is
released under **CC-BY-SA-3.0-RO** (© Institutul Național al Patrimoniului /
CIMEC); LMI data originates from the Romanian Ministry of Culture and the
National Institute of Heritage; Europeana metadata is used under its open-data
terms; postcards use `{{DP-ro-1956}}` where applicable. Check each source before
reusing or redistributing its data.
