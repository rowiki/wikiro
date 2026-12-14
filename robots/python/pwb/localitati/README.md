# localitati — Romanian localities bots

A collection of Pywikibot scripts used on the Romanian Wikipedia
(`ro.wikipedia.org`), Wikidata and OpenStreetMap to maintain articles and
structured data about Romanian administrative units and settlements
(*județe*, *municipii*, *orașe*, *comune* and *sate*).

Most bots are driven by the **SIRUTA** classification code, which is the
stable identifier for Romanian localities and is stored on Wikidata as
[P843](https://www.wikidata.org/wiki/Property:P843). The scripts read SIRUTA
data through the external
[`sirutalib`](https://github.com/strainu/SIRUTA) package and combine it with
Wikidata, Wikipedia infoboxes, Commons images and OSM.

## Contents

| Script | What it does | Runtime |
| --- | --- | --- |
| [`__init__.py`](#shared-configuration-__init__py) | Shared property map, county list and census definitions. | Python 3 |
| [`city_list.py`](#city_listpy) | Rebuilds the "Listă de localități din județul X" pages and county "Diviziuni administrative" sections from Wikidata. | Python 3 |
| [`city_infobox.py`](#city_infoboxpy) | Fills Romanian infoboxes with mayor, party, population, area, SIRUTA and postal code. | Python 2 (legacy) |
| [`create_image_gallery.py`](#create_image_gallerypy) | Builds Wiki Loves România image-coverage tables and galleries. | Python 3 |
| [`create_shortcuts.py`](#create_shortcutspy) | Creates `Cod:SIRUTA:<code>` redirects on ro.wikipedia. | Python 3 |
| [`fill_wikidata_info.py`](#fill_wikidata_infopy) | Main Wikidata enrichment bot (population, relations, Commons, coordinates, …). | Python 3 |
| [`meteo.py`](#meteopy) | Generates `{{Weather box}}` templates and climate paragraphs from ANM data. | Python 3.10+ |
| [`osm2wiki_template.py`](#osm2wiki_templatepy) | Copies OSM coordinates/postal codes into Wikipedia infoboxes. | Python 2 (legacy) |
| [`parse_siruta_images.py`](#parse_siruta_imagespy) | Matches Commons `{{SIRUTA}}` images to Wikidata items and creates Commons categories. | Python 3 |
| [`population_from_graphs.py`](#population_from_graphspy) | Adds census population statements from demography-graph CSV pages. | Python 3 |
| [`postal_codes.py`](#postal_codespy) | Postal-code lookup helper (SIRUTA → code range). | Python 2 (legacy) |
| [`redirect_1968.py`](#redirect_1968py) | Creates redirects for villages/communes abolished or renamed by Law 2/1968. | Python 3 |
| [`siruta_shortcuts.py`](#siruta_shortcutspy) | Validates/creates SIRUTA links in the `Cod:` namespace. | Python 2 (legacy) |
| [`wiki2osm_links.py`](#wiki2osm_linkspy--wiki2osm_links2py) | Pushes Wikipedia article links to matching OSM nodes. | Python 2 (legacy) |
| [`wiki2osm_links2.py`](#wiki2osm_linkspy--wiki2osm_links2py) | Variant of `wiki2osm_links.py` with deleted/unnamed-node recovery. | Python 2 (legacy) |

> **Legacy scripts.** Files marked *Python 2 (legacy)* use Python 2 syntax
> (`print` statements, `<>`, `urllib2`, `sys.maxint`) and the old
> `wikipedia`/Pywikipedia module names. They are kept for reference and need
> porting before they can run on the current Pywikibot.

## Shared configuration (`__init__.py`)

`__init__.py` is not a bot. It exposes a single `config` dictionary used by the
other scripts:

- **`properties`** — maps Romanian infobox/label names (`Denumire`, `Coord`,
  `imagine`, `SIRUTA`, `populație`, …) to a tuple of
  `(Wikidata property, mandatory, datatype)`. Examples: `Coord → P625`,
  `SIRUTA → P843`, `populație → P1082`, `primar → P6`.
- **`counties`** — the 41 counties of Romania (without `București`).
- **`all_counties`** — `counties` plus `București`.
- **`censuses`** — census year → Wikidata item, display name, month and day.
  Covers 1859/1860 through 2021.

## Prerequisites

- **Pywikibot** from this repository (`pwb.py` at the repository root) with a
  working `user-config.py` and bot credentials for ro.wikipedia / Wikidata.
- **Python 3.10+** for `meteo.py`; Python 3 for the other modern scripts.
- **[`sirutalib`](https://github.com/strainu/SIRUTA)** — provides
  `SirutaDatabase()` (`get_siruta_list`, `get_type`, `get_name`,
  `get_sup_code`, `get_inf_codes`, `get_postal_code`, …). It is not vendored
  here.
- **[`ro_climate`](../../../../../ro_climate)** — local ANM climate client used
  by `meteo.py`.
- **Optional:** `OsmApi` and `catlib` for the `wiki2osm_*` scripts, and a
  Mapillary API key for `create_image_gallery.py -mapillary`.

## Running

Run scripts through the repository's `pwb.py` from the repository root:

```bash
python pwb.py wikiro/robots/python/pwb/localitati/city_list
python pwb.py wikiro/robots/python/pwb/localitati/meteo -page:"Cluj-Napoca"
python pwb.py wikiro/robots/python/pwb/localitati/fill_wikidata_info
```

Many scripts open data files relative to the **current working directory**
rather than to this folder, so copy or symlink the required CSV/JSON files
next to where you run the bot. `meteo.py` also appends `ro_climate` to
`sys.path`, so it expects to run from the repository root (or with
`ro_climate` installed/importable).

## Script details

### `city_list.py`

Builds two kinds of pages from a Wikidata SPARQL query:

1. A full page `Listă de localități din județul <county>` containing all
   municipalities, towns, communes and (optionally) component villages.
2. The `Diviziuni administrative` section of `Județul <county>`.

The query selects items that are instances of municipality (`Q640364`), town
(`Q16858213`) or commune (`Q659103`), are located in the county (`P131`) whose
SIRUTA matches the county, and have a SIRUTA code. It renders
`{{Element listă localități}}` rows inside `{{Început tabel localități}}` /
`{{Sfârșit tabel localități}}`, using labels, images, flags, coats of arms,
population and area.

- `CityListBuilder(county, uat_only=False)` includes component villages via
  `P1383`; `uat_only=True` lists only the administrative units.
- `publish(title, section=None)` replaces a whole page or just one section.
- The built-in `confirm()` always returns `True`, so **the bot writes without
  prompting**. Review changes before running it at scale.
- `__main__` loops over every county in `config['counties']` and updates both
  the list page and the county section.

### `city_infobox.py`

Legacy Python 2 bot that reads two CSV files and updates the Romanian infobox
templates (`Cutie Comune România`, `Infobox Sectoare București`,
`Infocaseta Așezare`, and their aliases):

- `ro_statistici.csv` — population, county, SIRUTA and postal code.
- `ro_uat_primari_2012.csv` — 2012 mayors and parties.

It fills `primar`, `partid`, `ales`, `populație`, `recensământ`, `siruta`,
`densitate` and `cod-poștal`, removes empty postal codes for communes, and
writes only when the rendered template actually changes.

Options: `-lang:<code>`, `-start:<article>`, `-all` (accept every change
without prompting); `-summary` is handled by Pywikibot.

### `create_image_gallery.py`

Maintains the **Wiki Loves România** image-coverage pages. For every item with
a SIRUTA code it looks for an image in this order:

1. Wikidata `P18` (`imagine`).
2. A parent item image (currently disabled in the query).
3. The article's page image, filtered against a blacklist of maps, coats of
   arms, SVG and 3D images.
4. A placeholder (`File:Replace this image - temple.JPG`).

It writes a sortable table per county to
`Wikipedia:Wiki Loves România/<county>` and refreshes the coverage-statistics
table on the main project page.

Options: `-fix` (add the article's Commons page image to Wikidata),
`-always` (accept all prompts), `-mapillary` (query Mapillary near the
coordinates and dump `mapillary_cities_pictures.json`).

### `create_shortcuts.py`

Queries Wikidata for all items with a SIRUTA code and a ro.wikipedia sitelink,
then creates `Cod:SIRUTA:<code>` redirects pointing at the article (following
existing redirects). Skips codes that already exist and articles that do not
exist. See [[ro:Wikipedia:Coduri]] for the `Cod:` namespace convention.

### `fill_wikidata_info.py`

The main Wikidata enrichment framework. It walks all items referenced by
[P843](https://www.wikidata.org/wiki/Property:P843) and runs a configurable
list of workers built on `wikidata.robot_romania`:

| Worker | Adds / fixes |
| --- | --- |
| `PopulationProcessing` | `P1082` population with census date (`P585`) and method (`P459`) qualifiers. |
| `CommonsProcessing` | `P373` Commons category, derived from the infobox or county name. |
| `DiacriticsProcessing` | Corrects Romanian diacritics in labels and creates `â → î` redirects. |
| `CountyProcessing` | Checks ISO 3166-2 codes and (optionally) Commons subcategories. |
| `PostCodeProcessing` | `P281` postal code from the `PostalCodes` database. |
| `URLProcessing` | `P856` official website from the infobox. |
| `ImageProcessing` | `P18` image, used by `create_image_gallery.py`. |
| `SIRUTAProcessing` | `P131` parent SIRUTA (`SIRUTASUP`). |
| `RelationsProcessing` | `P31` type, `P1383` subdivisions, `P1376` seat. |
| `TimezoneProcessing` | `P421` time zone with `P1264` validity qualifiers. |
| `CoordProcessing` | `P625` coordinates, validated against Romania's bounding box. |

In `main()` only `PopulationProcessing` is enabled by default (2021 census).
Uncomment the other `bot.workers.append(...)` lines to enable them. The bot
reads `ro_lmi_db.json` (monument database) and `populatie_2021_sate.csv`
(population keyed by SIRUTA) from the working directory.

### `meteo.py`

Generates a metric-only `{{Weather box}}` and a Romanian climate paragraph for
a locality. Data come from `ro_climate` (ANM daily gridded cube and station
observations); the location comes from Wikidata `P3896` (geoshape, preferred)
or `P625` (coordinates), with the wiki page coordinates as fallback.

- Default period: **2001–2025**; override with `-start-year:` / `-end-year:`.
- Compares the mean temperature and annual precipitation with **1961–2000**.
- Skips pages with a non-automatic weather box; replaces an existing automatic
  one. Writes the paragraph and box between
  `<!-- Început secțiune meteo -->` and `<!-- Sfârșit secțiune meteo -->`.
- Places the block in `Climă`/`Climat`, under `Geografie`, after an
  `Etimologie` section, before `Demografie`, or before the trailing sections,
  depending on what the page already has.

Options: any Pywikibot generator (`-page:`, `-cat:`, `-limit:`, …),
`-start-year:`, `-end-year:`, `-force` (rebuild an existing marked section),
`-dry-run` (show the diff without saving). With no generator it processes all
ro.wikipedia pages whose Wikidata item has a SIRUTA code.

```bash
python pwb.py wikiro/robots/python/pwb/localitati/meteo -page:"Cluj-Napoca"
python pwb.py wikiro/robots/python/pwb/localitati/meteo \
    -page:"Cluj-Napoca" -start-year:1991 -end-year:2020 -dry-run
```

### `osm2wiki_template.py`

Legacy Python 2 bot. Reads `osmcoord2wiki.csv` (produced by the `wiki2osm`
pipeline) and writes the OSM latitude/longitude and postal code into the
article's infobox (`CutieSate`, `Infocaseta Așezare`, …), inserting the
coordinate keys in the conventional order and removing the old `coordonate`
parameter.

Options: `-lang:<code>`, `-start:<article>`.

### `parse_siruta_images.py`

Scans Commons files that transclude the `{{SIRUTA|<code>}}` template, groups
them by SIRUTA code, then finds Wikidata items that have a SIRUTA code but no
`P18` image. For each candidate it prints a Commons search link, asks the user
to choose an image, adds `P18`, and creates the matching Commons category
(with `{{SIRUTA}}` and the right parent category) when `P373` is missing. It
can also add the category to the chosen images.

### `population_from_graphs.py`

Reads the CSV data behind the `{{Grafic demografie}}` template (subpages of
`Format:Grafic demografie`) and adds `P1082` population statements for the
census years defined in its `censusItems` table. If a statement for a census
already exists, it moves the census item from the `P459` method qualifier to a
`P248` reference. `process_update_population()` (the default entry point)
only touches the 2021 census statements.

### `postal_codes.py`

Helper class `PostalCodes(bucharest_file, big_file, small_file)` that reads
`codp_B.csv`, `codp_50k.csv` and `codp_1k.csv` and builds a SIRUTA → postal
code range map. `getFromSIRUTA(code)` returns a single code or a
`000000–000000` range. Used by `fill_wikidata_info.py`'s postal-code worker.
The module is Python 2 only (`sys.maxint`) and includes a small CLI demo.

### `redirect_1968.py`

Creates redirects for settlements abolished or renamed by **Law 2/1968**,
using `sate_desfiintate.csv` and `sate_redenumite.csv`. Each row is
`county, old name, old commune, new name, new commune`. It only overwrites
redirects previously created by `Strainubot`, resolves the current target
(with `(commune), county`, `, county` and bare-title fallbacks), and also
redirects the old commune article when the commune changed.

The file names and starting row (`545` for the abolished list, `1` for the
renamed list) are hard-coded in `__main__`.

### `siruta_shortcuts.py`

Legacy Python 2 bot that iterates the whole SIRUTA database and checks whether
the expected `Cod:SIRUTA:<code>` target exists: `Comuna <name>, <county>` for
communes, the city title for towns/municipalities, `Județul <name>` for
counties, and `Name (commune), county` for villages. The actual `page.put()`
is commented out, so today it is primarily a **validation/reporting** tool.
See [[ro:Wikipedia:Coduri]].

### `wiki2osm_links.py` / `wiki2osm_links2.py`

Legacy Python 2 / GPLv2 bots that connect Wikipedia and OpenStreetMap in two
stages:

1. `fetchWikiArticles()` parses articles using the `{{CutieSate}}` family of
   templates (falling back to GeoHack links), extracting title, URL, decimal
   coordinates, a "needs update" flag and the postal code into
   `wikilinks2osm.csv`.
2. `writeToOsm()` searches OSM by coordinates and then by name (Nominatim),
   checks the parent commune and county, and adds a `wikipedia=ro:<title>` tag
   to the matching node. Results are appended to `osmcoord2wiki.csv`.

`wiki2osm_links2.py` is a near-duplicate that additionally recovers deleted
nodes and nodes without a `name` tag via `reuploadVillage()`.

Requirements: `OsmApi`, an OSM password file (`osmpasswd`), and a Nominatim
contact e-mail. Options: `-always` (no prompts), `-startPage:<title>`.

## Data files

The bots expect these files in `wikiro/data/localitati/` (or in the working
directory, depending on the script):

| File | Contents |
| --- | --- |
| `ro_statistici.csv` | Per-SIRUTA statistics: county, population, households, employed persons, etc. Used by `city_infobox.py`. |
| `ro_uat_primari_2012.csv` | 2012 mayors, parties and county/SIRUTA keys. Used by `city_infobox.py`. |
| `pop_2011_ro_data.sql` | PostgreSQL dump of 2011 census population for Romania. |
| `pop_2002_ro_data.sql` | PostgreSQL dump of 2002 census population for Romania. |
| `pop_2011_hu_data_full.sql` | 2011 census population for Hungarian localities (full dump). |
| `pop_2011_hr_data.sql` | 2011 census population for Croatian localities. |
| `pop_2011_bg_data.sql` | 2011 census population for Bulgarian localities. |

Other scripts read their own inputs from the working directory:
`populatie_2021_sate.csv` and `ro_lmi_db.json` (`fill_wikidata_info.py`),
`sate_desfiintate.csv` / `sate_redenumite.csv` (`redirect_1968.py`),
`codp_B.csv` / `codp_50k.csv` / `codp_1k.csv` (`postal_codes.py`), and
`wikilinks2osm.csv` / `osmcoord2wiki.csv` (the `wiki2osm` pair).

## Related code

- `wikiro/robots/python/pwb/wikidata/robot_romania.py` — the `ItemUtils`,
  `WorkItem` and `WikidataBot` framework used by `fill_wikidata_info.py` and
  `population_from_graphs.py`.
- `wikiro/robots/python/pwb/strainu_functions.py` — template parsing and
  Romanian capitalization helpers.
- `wikiro/robots/python/pwb/csvUtils.py` — CSV-to-JSON helper.
- `wikiro/robots/python/geo/` — newer/duplicate OSM and Mapillary helpers,
  including `mapillary.py` used by `create_image_gallery.py`.
- `ro_climate/` — climate data client used by `meteo.py`.

## License

Individual scripts carry their own headers. Unless stated otherwise they are
distributed under the **MIT license** (© Strainu). The `wiki2osm_links*.py`
scripts are **GPLv2**. Census and SIRUTA data remain subject to their original
sources' terms.
