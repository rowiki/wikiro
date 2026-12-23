package org.wikipedia.ro.ukraine;

import static org.apache.commons.lang3.StringUtils.defaultString;
import static org.apache.commons.lang3.StringUtils.substringBefore;
import static org.apache.commons.lang3.StringUtils.trimToNull;

import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.text.ParseException;
import java.text.RuleBasedCollator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.security.auth.login.FailedLoginException;
import javax.security.auth.login.LoginException;

import org.wikibase.Wikibase;
import org.wikibase.WikibaseException;
import org.wikibase.WikibasePropertyFactory;
import org.wikibase.data.Claim;
import org.wikibase.data.Entity;
import org.wikibase.data.Item;
import org.wikibase.data.LanguageString;
import org.wikibase.data.Property;
import org.wikibase.data.Rank;
import org.wikibase.data.Sitelink;
import org.wikibase.data.Snak;
import org.wikibase.data.Time;
import org.wikipedia.Wiki;
import org.wikipedia.ro.cache.WikidataEntitiesCache;
import org.wikipedia.ro.model.WikiTemplate;
import org.wikipedia.ro.parser.ParseResult;
import org.wikipedia.ro.parser.WikiTemplateParser;
import org.wikipedia.ro.translit.IcuTransliterationService;
import org.wikipedia.ro.utility.AbstractExecutable;
import org.wikipedia.ro.utils.LinkUtils;

import com.github.difflib.DiffUtils;
import com.github.difflib.UnifiedDiffUtils;

public class UkraineSettlementsUpdater extends AbstractExecutable {

    private static final String UKRAINE_REGIONS_CATEGORY = "Categorie:Regiuni ale Ucrainei";
    private static final String REGION_FILTER_PROPERTY = "ukraine.updater.region";
    private static final String APPLY_CHANGES_PROPERTY = "ukraine.updater.applyChanges";
    private static final String FORCE_LOGIN_PROPERTY = "ukraine.updater.forceLogin";

    private static final String REGION_CATEGORY_PREFIX = "Categorie:Regiunea ";
    private static final String[] SETTLEMENT_CATEGORY_PATTERNS = {
        "Categorie:Sate din regiunea %s",
        "Categorie:Așezări de tip urban din regiunea %s",
        "Categorie:Orașe raionale din regiunea %s",
        "Categorie:Orașe regionale din regiunea %s",
        "Categorie:Așezări rurale din regiunea %s"
    };

    /** P131 = "located in administrative territorial entity" */
    private static final Property P131 = WikibasePropertyFactory.getWikibaseProperty("P131");
    /** P31 = "instance of" */
    private static final Property P31 = WikibasePropertyFactory.getWikibaseProperty("P31");
    /** P36 = "capital" */
    private static final Property P36 = WikibasePropertyFactory.getWikibaseProperty("P36");
    /** P138 = "named after" */
    private static final Property P138 = WikibasePropertyFactory.getWikibaseProperty("P138");

    /** P1448 = "official name" */
    private static final Property P1448 = WikibasePropertyFactory.getWikibaseProperty("P1448");

    /** P1383 = "contains administrative territorial entity" */
    private static final Property P1383 = WikibasePropertyFactory.getWikibaseProperty("P1383");

    /** P582 = "end time" */
    private static final Property P582 = WikibasePropertyFactory.getWikibaseProperty("P582");

    /** P576 = "dissolved, abolished or demolished date" */
    private static final Property P576 = WikibasePropertyFactory.getWikibaseProperty("P576");

    /** P571 = "inception" */
    private static final Property P571 = WikibasePropertyFactory.getWikibaseProperty("P571");

    /** P580 = "start time" */
    private static final Property P580 = WikibasePropertyFactory.getWikibaseProperty("P580");

    /** Q19356062 = "hromada of Ukraine" */
    private static final String HROMADA_QID = "Q19356062";
    /** Q1267632 = "raion of Ukraine" */
    private static final String RAION_QID = "Q1267632";

    /** Q4100864 = "urban-type settlement" */
    private static final String URBAN_TYPE_SETTLEMENT_QID = "Q4100864";
    private static final String REGIONAL_CITY_QID = "Q5123999";
    private static final String RAIONAL_CITY_QID = "Q12131624";
    private static final String URBAN_SETTLEMENT_QID = "Q2989457";
    private static final String VILLAGE_QID = "Q21672098";
    private static final String HUMAN_SETTLEMENT_QID = "Q486972";

    /** Instance-of values of rural settlements (селище), written as hamlets on rowiki:
     *  human settlement, rural settlement in Ukraine, posyolok, hamlet */
    private static final Set<String> HAMLET_TYPE_QIDS = Set.of(
            HUMAN_SETTLEMENT_QID, "Q121366249", "Q2514025", "Q5084");
    /** Q532 = "village", sometimes used instead of Q21672098 */
    private static final String GENERIC_VILLAGE_QID = "Q532";

    private static final Pattern VILLAGE_CATEGORY_LINK_PATTERN =
            Pattern.compile("(\\[\\[\\s*Categorie\\s*:\\s*)Sate din ");
    private static final Pattern HAMLET_CATEGORY_LINK_PATTERN =
            Pattern.compile("\\[\\[\\s*(Categorie:Așezări rurale din [^|\\]]+?)\\s*(?:\\|[^\\]]*)?\\]\\]");

    /** Instance-of values of the settlements for which missing articles are created */
    private static final String[] MISSING_SETTLEMENT_TYPE_QIDS = {VILLAGE_QID,
        URBAN_TYPE_SETTLEMENT_QID, URBAN_SETTLEMENT_QID, RAIONAL_CITY_QID, REGIONAL_CITY_QID,
        HUMAN_SETTLEMENT_QID, "Q121366249", "Q2514025", GENERIC_VILLAGE_QID, "Q5084"};

    /** Instance-of values excluding an item from missing-article creation: neighbourhood,
     *  quarter, former administrative entity, former entity, ghost town, abandoned village */
    private static final String[] MISSING_SETTLEMENT_EXCLUDED_TYPE_QIDS = {"Q123705",
        "Q2983893", "Q19953632", "Q15893266", "Q74047", "Q350895"};

    private static final Pattern DISAMBIGUATION_TEMPLATE_PATTERN =
            Pattern.compile("(?iu)\\{\\{\\s*(?:dezambiguizare|dezambig|dez|disambig|dab)\\s*[|}]");

    /** Q114072597 = "former district of Ukraine" */
    private static final String FORMER_DISTRICT_QID = "Q114072597";

    /** Regions where existing Romanian names/titles predate the 2020 reform and are kept as-is
     *  (Romanian labels are preferred over transliterations), instead of being renamed. */
    private static final Set<String> RO_NAME_REGIONS = Set.of("Cernăuți");

    /** Regions where Romanian names are kept only within {@link #RO_NAME_RAION_QIDS}. */
    private static final Set<String> PARTIAL_RO_NAME_REGIONS = Set.of("Transcarpatia", "Odesa");

    /** New raions where Romanian names are kept: Rahiv, Tiachiv (Transcarpatia),
     *  Izmail, Bolhrad, Cetatea Albă (Odesa). */
    private static final Set<String> RO_NAME_RAION_QIDS = Set.of(
            "Q103820074", "Q104539085", "Q103842911", "Q103842904", "Q103842889");

    /** Old raions and old communes are named after their capital/eponym as named in January 2014. */
    static final long HISTORICAL_NAME_REFERENCE_YEAR = 2014;

    private static final String COMMUNE_CATEGORY_PATTERN = "Categorie:Comune din regiunea %s";

    /** Ending of the lead of an article about a commune made up of a single village */
    static final Pattern SINGLE_VILLAGE_COMMUNE_PATTERN = Pattern.compile(
            "form(?:at|ată)\\s+(?:numai|doar|exclusiv)\\s+din\\s+satul\\s+de\\s+re[șş]edin[țţ]ă\\.?");

    /** Infobox parameters that only make sense for a commune */
    private static final Pattern COMMUNE_INFOBOX_PARAM_PATTERN = Pattern.compile(
            "(?m)^\\s*\\|\\s*(?:resedinta|reședința|componenta_stil|componenta|p\\d+)\\s*=.*(?:\\r?\\n)?");

    /** The nume infobox parameter (the name comes from Wikidata), not nume_nativ etc. */
    private static final Pattern INFOBOX_NUME_PATTERN = Pattern.compile(
            "\\|[ \\t]*nume[ \\t]*=(?:\\[\\[[^\\]]*\\]\\]|\\{\\{[^{}]*\\}\\}|[^|}\\[{])*");

    /** The nume_nativ infobox parameter: name, value and the whitespace before the next parameter */
    private static final Pattern INFOBOX_NUME_NATIV_PATTERN = Pattern.compile(
            "(\\|[ \\t]*nume_nativ[ \\t]*=)(?:\\[\\[[^\\]]*\\]\\]|\\{\\{[^{}]*\\}\\}|[^|}\\[{])*?(\\s*)(?=[|}])");

    /** The tip_asezare infobox parameter, whose value may contain links or templates */
    private static final Pattern INFOBOX_TIP_ASEZARE_PATTERN = Pattern.compile(
            "\\|[ \\t]*tip_asezare[ \\t]*=(?:\\[\\[[^\\]]*\\]\\]|\\{\\{[^{}]*\\}\\}|[^|}\\[{])*");

    private static final Pattern LEAD_BOLD_NAME_PATTERN = Pattern.compile("'''([^']+)'''");
    private static final Pattern OLD_COMMUNE_TITLE_PATTERN =
            Pattern.compile("^(Comuna\\s+)([^,]+?)(\\s*(?:,.*)?)$");

    /** Pattern to extract old commune wikilink from article intro */
    private static final Pattern OLD_COMMUNE_LINK_PATTERN =
            Pattern.compile("(\\[\\[Comuna\\s+[^\\]]+\\]\\])");

    /** Pattern to extract old raion wikilink from article intro */
    private static final Pattern OLD_RAION_LINK_PATTERN =
            Pattern.compile("(\\[\\[Raionul\\s+[^\\]]+\\]\\])");

    /** Detect if the settlement was a commune capital from the intro text, regardless of tense/verb
     *  or phrasing (e.g. "este reședința", "a fost reședința", "localitatea de reședință"),
     *  and regardless of ș/ş and ț/ţ diacritic encoding */
    private static final Pattern RESIDENCE_PATTERN =
            Pattern.compile("re[șş]edin[țţ]");

    /** Pattern to extract the hromada wikilink from the Ukrainian Wikipedia infobox */
    private static final Pattern UK_INFOBOX_HROMADA_PATTERN =
            Pattern.compile("\\|\\s*громада\\s*=\\s*\\[\\[([^|\\]]+)(?:\\||\\]\\])",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern WIKIDATA_AUTH_FAILURE_PATTERN = Pattern.compile(
            "assert(?:user|bot)failed|not logged in|notloggedin|must be logged in|login required"
                    + "|readapidenied|permissiondenied|permission denied|badtoken|invalid csrf"
                    + "|HTTP (?:error )?(?:401|403)",
            Pattern.CASE_INSENSITIVE);

    /** Infobox parameters removed from the kept infobox: geographical coordinates and the image */
    private static final String[] INFOBOX_PARAMS_TO_REMOVE =
            {"latd", "latm", "lats", "latNS", "longd", "longm", "longs", "longEV", "imagine"};

    private static final String INTRODUCERE_ASEZARE_TEMPLATE = "{{Introducere așezare}}";

    private static final String TRANSLIT_MODULE_URL =
            "https://ro.wikipedia.org/w/index.php?title=Modul:Transliteration/langdata&action=raw";

    private static final int MEMORY_LOG_INTERVAL = 50;
    private static final int API_MAX_LAG_SECONDS = 60;
    private static final String ROMANIAN_COLLATION_RULES =
            "<  0 < 1 < 2 < 3 < 4 < 5 < 6 < 7 < 8 < 9 "
            + "< a, A < ă, Ă < â, Â‚ < b, B < c, C < d, D < e, E < f, F < g, G < h, H < i, I"
            + "< î, Î < j, J < k, K < l, L < m, M < n, N < o, O < p, P < q, Q < r, R"
            + "< s, S < ș, Ș < t, T < ț, Ț < u, U < v, V < w, W < x, X < y, Y < z, Z";
    private static final RuleBasedCollator ROMANIAN_COLLATOR = createRomanianCollator();

    IcuTransliterationService transliterationService;
    Wiki ukWiki;
    private WikidataEntitiesCache wikidataCache;
    private PrintWriter renamingsReport;
    private PrintWriter adminLinksReport;
    private PrintWriter hromadaMismatchReport;
    private PrintWriter raionMismatchReport;
    private PrintWriter oldNamesReport;
    private PrintWriter oldRaionsReport;
    private PrintWriter oldCommunesReport;
    private PrintWriter hromadasReport;
    private PrintWriter newRaionsReport;
    private PrintWriter textChangesReport;
    private PrintWriter missingSettlementsReport;
    private PrintWriter wikidataLabelsReport;
    private final Set<String> loggedRaionMismatches = new LinkedHashSet<>();
    private final Set<String> checkedHamletCategories = new LinkedHashSet<>();
    private final Set<String> loggedRaionInteriorCircumflex = new LinkedHashSet<>();
    private Map<String, OldCommuneData> oldCommunes = new LinkedHashMap<>();
    private Map<String, OldRaionData> oldRaions = new LinkedHashMap<>();
    private Map<String, NewHromadaData> newHromadas = new LinkedHashMap<>();
    private Map<String, NewRaionData> newRaions = new LinkedHashMap<>();
    private Map<String, Optional<String>> oldRaionNewNames = new LinkedHashMap<>();
    /** Settlement renames of the current region, resolved together once all its settlements are seen. */
    private Map<String, SettlementTitleCandidate> pendingSettlementRenames = new LinkedHashMap<>();
    /** Titles proposed for settlements earlier in this run (title -> page), so dry runs see them too. */
    private final Map<String, String> claimedSettlementTitles = new LinkedHashMap<>();
    /** "Name, Raion" titles shared by several settlements, kept free for a disambiguation page. */
    private final Set<String> ambiguousSettlementTitles = new LinkedHashSet<>();
    private boolean wikidataLoggedIn;
    private final MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();

    @Override
    protected void init() throws IOException, FailedLoginException {
        wiki = Wiki.newSession("ro.wikipedia.org");
        dwiki = new Wikibase();
        wikidataCache = new WikidataEntitiesCache(dwiki);
        if (shouldLogin()) {
            wikiCreds = identifyCredentials("rowiki");
            wiki.login(wikiCreds.username, wikiCreds.password);
        }
        wikipediaSetup();
        if (shouldForceLogin()) {
            try {
                loginToWikidata();
            } catch (WikibaseException e) {
                throw new IOException("Could not log in to Wikidata", e);
            }
        }
    }

    private void wikipediaSetup() {
        wiki.setMarkBot(true);
        dwiki.setMarkBot(true);
        wiki.setMaxLag(API_MAX_LAG_SECONDS);
        dwiki.setMaxLag(API_MAX_LAG_SECONDS);
        wiki.setAssertionMode(shouldLogin() ? Wiki.ASSERT_USER : Wiki.ASSERT_NONE);
        dwiki.setAssertionMode(Wiki.ASSERT_NONE);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (wikidataLoggedIn) {
                dwiki.logout();
            }
        }));
    }

    @Override
    protected void execute() throws IOException, WikibaseException, LoginException {
        transliterationService = IcuTransliterationService.fromLuaUrl(TRANSLIT_MODULE_URL);
        ukWiki = Wiki.newSession("uk.wikipedia.org");
        ukWiki.setMaxLag(API_MAX_LAG_SECONDS);

        renamingsReport = new PrintWriter(new FileWriter("report-renamings.txt"), true);
        adminLinksReport = new PrintWriter(new FileWriter("report-admin-links.txt"), true);
        hromadaMismatchReport = new PrintWriter(new FileWriter("report-hromada-mismatch.txt"), true);
        raionMismatchReport = new PrintWriter(new FileWriter("report-raion-mismatch.txt"), true);
        oldNamesReport = new PrintWriter(new FileWriter("report-old-names.txt"), true);
        oldRaionsReport = new PrintWriter(new FileWriter("report-old-raions.txt"), true);
        oldCommunesReport = new PrintWriter(new FileWriter("report-old-communes.txt"), true);
        hromadasReport = new PrintWriter(new FileWriter("report-hromadas.txt"), true);
        newRaionsReport = new PrintWriter(new FileWriter("report-new-raions.txt"), true);
        textChangesReport = new PrintWriter(new FileWriter("report-text-changes.txt"), true);
        missingSettlementsReport = new PrintWriter(
                new FileWriter("report-missing-settlements.txt"), true);
        wikidataLabelsReport = new PrintWriter(new FileWriter("report-wikidata-labels.txt"), true);
        System.out.println(shouldApplyChanges()
                ? "Mode: APPLY CHANGES"
                : "Mode: LOG ONLY (use -D" + APPLY_CHANGES_PROPERTY + "=true to apply edits)"
                        + (shouldForceLogin() ? ", logged in" : ""));
        oldRaionsReport.println("RUN STARTED: " + java.time.Instant.now());
        oldCommunesReport.println("RUN STARTED: " + java.time.Instant.now());

        try {
            List<String> regionCategories = wiki.getCategoryMembers(
                    UKRAINE_REGIONS_CATEGORY, Wiki.CATEGORY_NAMESPACE);

            int processedCount = 0;
            logMemoryUsage("Start");

            for (String regionCategory : regionCategories) {
                String regionName = extractRegionName(regionCategory);
                if (regionName == null || regionName.isEmpty()) {
                    continue;
                }
                String regionFilter = System.getProperty(REGION_FILTER_PROPERTY);
                if (regionFilter != null && !regionFilter.equalsIgnoreCase(regionName)) {
                    continue;
                }
                oldCommunes = new LinkedHashMap<>();
                oldRaions = new LinkedHashMap<>();
                newHromadas = new LinkedHashMap<>();
                newRaions = new LinkedHashMap<>();
                oldRaionNewNames = new LinkedHashMap<>();
                pendingSettlementRenames = new LinkedHashMap<>();

                // Settlements are first looked up, so that the titles (and the Wikidata
                // descriptions of same-name settlements) are chosen for the whole region at once.
                List<SettlementData> regionSettlements = new ArrayList<>();
                for (String pattern : SETTLEMENT_CATEGORY_PATTERNS) {
                    String settlementCategory = String.format(pattern, regionName);
                    String settlementType = settlementTypeFromPattern(pattern);
                    List<String> settlements;
                    try {
                        settlements = wiki.getCategoryMembers(settlementCategory, Wiki.MAIN_NAMESPACE);
                    } catch (IOException e) {
                        System.err.println("Could not get members of " + settlementCategory + ": " + e);
                        continue;
                    }
                    for (String settlement : settlements) {
                        try {
                            Optional.ofNullable(analyzeSettlement(settlement, regionName, settlementType))
                                    .ifPresent(regionSettlements::add);
                        } catch (IOException e) {
                            System.err.println("Could not process settlement " + settlement + ": " + e);
                        }
                    }
                }
                for (String commune : findSingleVillageCommuneArticles(regionName)) {
                    try {
                        Optional.ofNullable(analyzeSettlement(commune, regionName, "un sat"))
                                .ifPresent(regionSettlements::add);
                    } catch (IOException e) {
                        System.err.println("Could not process single-village commune " + commune + ": " + e);
                    }
                }
                SettlementTitlePlan titlePlan = planPendingSettlementTitles();
                Set<String> ambiguousPages = new LinkedHashSet<>();
                titlePlan.ambiguous().values().forEach(members -> members
                        .forEach(member -> ambiguousPages.add(member.pageName())));
                for (SettlementData settlement : regionSettlements) {
                    try {
                        processSettlement(settlement, ambiguousPages.contains(settlement.pageName()));
                    } catch (IOException e) {
                        System.err.println("Could not process settlement " + settlement.pageName()
                                + ": " + e);
                    }
                    processedCount++;
                    if (processedCount % MEMORY_LOG_INTERVAL == 0) {
                        logMemoryUsage("After " + processedCount + " settlements");
                    }
                }
                renamePendingSettlements(titlePlan);
                processOldCommunes(regionName);
                processOldRaions(regionName);
                processMissingSettlements(regionName);
                processNewHromadas(regionName);
                processNewRaions(regionName);
            }
            logMemoryUsage("End (" + processedCount + " settlements total)");
        } finally {
            oldRaionsReport.println("RUN FINISHED: " + java.time.Instant.now());
            oldCommunesReport.println("RUN FINISHED: " + java.time.Instant.now());
            renamingsReport.close();
            adminLinksReport.close();
            hromadaMismatchReport.close();
            raionMismatchReport.close();
            oldNamesReport.close();
            oldRaionsReport.close();
            oldCommunesReport.close();
            hromadasReport.close();
            newRaionsReport.close();
            textChangesReport.close();
            missingSettlementsReport.close();
        }
    }

    private String extractRegionName(String categoryName) {
        if (categoryName.startsWith(REGION_CATEGORY_PREFIX)) {
            return categoryName.substring(REGION_CATEGORY_PREFIX.length()).trim();
        }
        // Fallback: strip the "Categorie:" namespace prefix
        return categoryName.replaceFirst("^Categorie:", "").trim();
    }

    private static String settlementTypeFromPattern(String pattern) {
        if (pattern.startsWith("Categorie:Sate")) {
            return "un sat";
        } else if (pattern.startsWith("Categorie:Așezări rurale")) {
            return "o așezare rurală";
        } else if (pattern.startsWith("Categorie:Așezări de tip urban")) {
            return "o așezare de tip urban";
        } else {
            return "un oraș";
        }
    }

    /** What is looked up about a settlement article before its region's titles are planned. */
    private record SettlementData(String pageName, String regionName, String settlementType,
            boolean hamlet, Entity wdEntity, Entity hromadaEntity, Entity raionEntity,
            Entity singleVillageCommuneEntity, boolean useExistingRoName, String settlementName,
            String oldNames, String hromadaQid, String hromadaName, String raionQid,
            String raionName, String pageText) {}

    /**
     * Looks the settlement up (Wikidata items, names, article text) without changing anything
     * but the reports, and queues it for renaming. Returns null if it is to be skipped.
     */
    private SettlementData analyzeSettlement(String pageName, String regionName, String settlementType)
            throws IOException {
        Entity wdEntity = null;
        Entity hromadaEntity = null;
        Entity raionEntity = null;
        Entity singleVillageCommuneEntity = null;

        try {
            wdEntity = getWikidataEntityByArticle("rowiki", pageName);
            Entity village = findSingleVillageOfLinkedCommune(pageName, wdEntity);
            if (village != null) {
                Sitelink villageSitelink = village.getSitelinks().get("rowiki");
                if (villageSitelink != null) {
                    textChangesReport.println("SKIPPED " + pageName + ": linked to commune item "
                            + wdEntity.getId() + ", but village item " + village.getId()
                            + " already has the article [[" + villageSitelink.getPageName() + "]]");
                    return null;
                }
                singleVillageCommuneEntity = wdEntity;
                wdEntity = village;
            }
            if (wdEntity != null) {
                hromadaEntity = findHromada(wdEntity);
                if (hromadaEntity == null) {
                    hromadaEntity = findHromadaFromUkWiki(wdEntity);
                }
                raionEntity = findAncestorEntityByLabel(wdEntity, "raion", 3);
                if (raionEntity == null && hromadaEntity != null) {
                    raionEntity = findAncestorEntityByLabel(hromadaEntity, "raion", 2);
                }
            }
        } catch (WikibaseException e) {
            System.err.println("  Could not fetch Wikidata item for " + pageName
                    + ": " + e.getMessage());
        }

        boolean hamlet = wdEntity != null && ("un sat".equals(settlementType)
                || "o așezare rurală".equals(settlementType))
                && classifySettlement(wdEntity) == SettlementType.HAMLET;
        if (hamlet) {
            settlementType = "o așezare rurală";
        }

        // Areas with Romanian names keep their pre-existing Romanian name/title;
        // elsewhere the settlement is (re)named after a transliteration of its Ukrainian name.
        boolean useExistingRoName = prefersRomanianNames(regionName, raionEntity);
        String settlementName = resolveSettlementName(pageName, wdEntity, useExistingRoName);
        String oldNames = buildOldNamesParameters(wdEntity);
        if (oldNames != null) {
            String currentUkrainianName = getPreferredUkrainianNames(wdEntity);
            oldNamesReport.println((wdEntity != null ? wdEntity.getId() : "?")
                    + ": " + pageName + " -- new name=\"" + currentUkrainianName
                    + "\" (\"" + transliterateReportNames(currentUkrainianName) + "\") -- "
                    + oldNames);
        }

        // Hromada QID and name
        String hromadaQid = hromadaEntity != null ? hromadaEntity.getId() : null;
        String hromadaName = computeHromadaLabel(hromadaEntity, regionName, useExistingRoName);

        // New raion QID and name
        String raionQid = raionEntity != null ? raionEntity.getId() : null;
        String raionName = computeRaionName(raionEntity, regionName);

        String pageText = fetchPageText(pageName);
        if (SINGLE_VILLAGE_COMMUNE_PATTERN.matcher(extractIntro(pageText)).find()
                && (wdEntity == null || classifySettlement(wdEntity) != SettlementType.VILLAGE)) {
            textChangesReport.println("SKIPPED " + pageName
                    + ": single-village commune article not linked to a village item");
            return null;
        }

        if (!useExistingRoName && settlementName != null && !settlementName.isBlank()) {
            boolean plainNamePreferred = "un oraș".equals(settlementType) || isUrbanTypeSettlement(wdEntity);
            Entity hromadaForTitle = hromadaEntity;
            pendingSettlementRenames.put(pageName, new SettlementTitleCandidate(pageName,
                    settlementName, raionName, plainNamePreferred,
                    () -> hromadaDisambiguatedTitle(settlementName, raionName, hromadaForTitle),
                    new SettlementPlace(regionName, raionQid, hromadaQid, hromadaName)));
        }
        return new SettlementData(pageName, regionName, settlementType, hamlet, wdEntity,
                hromadaEntity, raionEntity, singleVillageCommuneEntity, useExistingRoName,
                settlementName, oldNames, hromadaQid, hromadaName, raionQid, raionName, pageText);
    }

    /**
     * Writes the settlement's changes: Wikidata description and label, article text. Settlements
     * sharing their "Name, Raion" title with others ({@code ambiguousName}) get the hromada in
     * their description from the start, as the plain one would collide on Wikidata.
     */
    private void processSettlement(SettlementData data, boolean ambiguousName) throws IOException {
        String pageName = data.pageName();
        String regionName = data.regionName();
        String settlementType = data.settlementType();
        boolean hamlet = data.hamlet();
        Entity wdEntity = data.wdEntity();
        Entity hromadaEntity = data.hromadaEntity();
        Entity raionEntity = data.raionEntity();
        String settlementName = data.settlementName();
        String oldNames = data.oldNames();
        String hromadaQid = data.hromadaQid();
        String hromadaName = data.hromadaName();
        String raionQid = data.raionQid();
        String raionName = data.raionName();
        boolean labelUpdated = false;

        if (data.singleVillageCommuneEntity() != null) {
            relinkSingleVillageCommune(pageName, data.singleVillageCommuneEntity(), wdEntity,
                    settlementName, regionName);
        }

        // Description before label: the new, more specific description makes label collisions
        // less likely; on collision, the hromada is added to the description.
        String hromadaDescription = null;
        if (wdEntity != null && !isOldCommuneItem(wdEntity)) {
            hromadaDescription = hromadaName == null ? null
                    : settlementDescription(settlementType, hromadaName, raionName, regionName);
            if (ambiguousName && hromadaDescription != null) {
                updateRomanianDescription(wdEntity, hromadaDescription);
            } else {
                updateRomanianDescription(wdEntity,
                        settlementDescription(settlementType, null, raionName, regionName),
                        hromadaDescription);
            }
        }

        if (!data.useExistingRoName()) {
            labelUpdated = updateRomanianLabel(wdEntity, isOldCommuneItem(wdEntity)
                    ? resolveOldCommuneLabel(wdEntity) : settlementName, hromadaDescription);
        }

        // --- Admin links report ---
        if (wdEntity != null) {
            String raionLink = buildAdminLink(raionEntity, "Raionul", raionName);
            String hromadaLink = buildAdminLink(hromadaEntity, null, hromadaName);
            adminLinksReport.println(wdEntity.getId() + ": " + pageName
                    + " -- raion " + raionLink + " -- hromada " + hromadaLink);
        }

        // Extract old admin info from the intro
        String pageText = data.pageText();
        String intro = extractIntro(pageText);

        boolean singleVillageCommune = SINGLE_VILLAGE_COMMUNE_PATTERN.matcher(intro).find();
        String oldCommuneLink = singleVillageCommune ? null
                : extractMatch(OLD_COMMUNE_LINK_PATTERN, intro);
        String oldRaionLink = extractMatch(OLD_RAION_LINK_PATTERN, singleVillageCommune
                ? intro.substring(Math.max(0, intro.indexOf("'''"))) : intro);
        boolean wasOldResidence = !singleVillageCommune && RESIDENCE_PATTERN.matcher(intro).find();
        registerOldCommune(oldCommuneLink, oldRaionLink, wdEntity, hromadaEntity, raionEntity,
                hromadaName,
                pageName);
        try {
            registerOldRaion(oldRaionLink, wdEntity, raionEntity, raionName);
            registerNewRaion(raionEntity, raionName, regionName, wdEntity);
        } catch (WikibaseException e) {
            System.err.printf("Could not resolve historical raion for %s: %s%n", pageName, e.getMessage());
        }
        registerNewHromada(hromadaEntity, raionEntity, raionName, wdEntity,
                settlementName, regionName);

        // An already converted single-village commune article: the old raion link belongs to the
        // "a format singur o comună" sentence, not to a 2017 membership sentence.
        boolean alreadyConverted = !singleVillageCommune
                && FORMER_SINGLE_VILLAGE_COMMUNE_PATTERN.matcher(intro).find();

        // Compose the new intro
        String newIntro = composeNewIntro(
                settlementName, settlementType, hromadaQid, hromadaName,
                raionQid, raionName, regionName, oldCommuneLink,
                singleVillageCommune || alreadyConverted ? null : oldRaionLink, wasOldResidence,
                oldNames);

        String normalizedPageText = setInfoboxNativeName(
                normalizeInfobox(pageText, labelUpdated), ukrainianNativeName(wdEntity));
        String newArticleText;
        if (singleVillageCommune) {
            if (!FORMER_SINGLE_VILLAGE_COMMUNE_PATTERN.matcher(pageText).find()) {
                newIntro += singleVillageCommuneHistory(wdEntity, oldRaionLink);
            }
            newArticleText = convertSingleVillageCommuneArticle(normalizedPageText, newIntro,
                    leadBoldName(intro), settlementName);
            newArticleText = convertCommuneCategories(newArticleText,
                    leadBoldName(intro), settlementName);
        } else {
            newArticleText = replaceInitialAdministrativePhrase(normalizedPageText, newIntro);
        }
        if (hamlet) {
            newArticleText = toHamletCategories(newArticleText);
            ensureHamletCategories(hamletCategories(newArticleText), textChangesReport);
        }

        System.out.println("=== " + pageName + " ===");
        System.out.println(newArticleText);
        System.out.println();

        textChangesReport.println("-------- " + pageName + " -------");
        textChangesReport.println(unifiedDiff(pageName, pageText, newArticleText));
        textChangesReport.println();

        if (!newArticleText.equals(pageText)) {
            applyArticleChange(pageName, newArticleText, singleVillageCommune
                    ? "Transformare din articol despre comună în articol despre sat"
                    : "Actualizare introducere și structură administrativă");
        }
    }

    /**
     * When a single-village commune article is linked to the commune item (and not to the village
     * item), returns the village item (the commune's P36), or null otherwise.
     */
    private Entity findSingleVillageOfLinkedCommune(String pageName, Entity linked)
            throws IOException, WikibaseException {
        if (linked == null || classifySettlement(linked) != SettlementType.UNKNOWN
                || !isOldCommuneItem(linked)) {
            return null;
        }
        String intro = extractIntro(fetchPageText(pageName));
        if (!SINGLE_VILLAGE_COMMUNE_PATTERN.matcher(intro).find()) {
            return null;
        }
        Entity village = firstClaimedEntity(linked, P36);
        return village != null && classifySettlement(village) == SettlementType.VILLAGE
                ? village : null;
    }

    private String fetchPageText(String pageName) throws IOException {
        List<String> texts = wiki.getPageText(Collections.singletonList(pageName));
        return defaultString(texts != null && !texts.isEmpty() ? texts.get(0) : null);
    }

    /**
     * Moves the rowiki sitelink of a single-village commune article from the commune item to the
     * village item, and turns the commune item into a former commune with the village's label.
     * The description is set before the label to avoid label/description collisions.
     */
    void relinkSingleVillageCommune(String pageName, Entity commune, Entity village,
            String villageName, String regionName) throws IOException {
        String line = "rowiki:" + pageName + " " + commune.getId() + " --> " + village.getId();
        if (!shouldApplyChanges()) {
            wikidataLabelsReport.println("PROPOSED SITELINK " + line);
        } else {
            try {
                if (!wikidataLoggedIn) {
                    loginToWikidata();
                }
                wikidataCache().setSitelink(commune.getId(), "rowiki", "");
                wikidataCache().setSitelink(village.getId(), "rowiki", pageName);
                wikidataLabelsReport.println("UPDATED SITELINK " + line);
            } catch (IOException | WikibaseException e) {
                wikidataLabelsReport.println("FAILED SITELINK " + line + ": " + e.getMessage());
                return;
            }
        }
        String intro = extractIntro(fetchPageText(pageName));
        String oldRaionTitle = wikilinkTarget(extractMatch(OLD_RAION_LINK_PATTERN,
                intro.substring(Math.max(0, intro.indexOf("'''")))));
        if (oldRaionTitle == null) {
            wikidataLabelsReport.println("SKIPPED " + commune.getId() + ": no old raion link in [["
                    + pageName + "]]; description and label not set");
            return;
        }
        updateRomanianDescription(commune, "fostă comună în raionul "
                + historicalRaionNameFromTitle(oldRaionTitle) + ", regiunea " + regionName
                + ", Ucraina");
        updateRomanianLabel(commune, villageName);
    }

    /**
     * Articles from the region's commune category whose lead says the commune consisted only
     * of its residence village; after the reform they must be about the village alone.
     */
    private List<String> findSingleVillageCommuneArticles(String regionName) {
        String category = String.format(COMMUNE_CATEGORY_PATTERN, regionName);
        List<String> result = new ArrayList<>();
        try {
            List<String> communes = wiki.getCategoryMembers(category, Wiki.MAIN_NAMESPACE);
            if (communes.isEmpty()) {
                return result;
            }
            List<String> texts = wiki.getPageText(communes);
            for (int index = 0; index < communes.size(); index++) {
                String text = texts != null && index < texts.size() ? texts.get(index) : null;
                if (text != null
                        && SINGLE_VILLAGE_COMMUNE_PATTERN.matcher(extractIntro(text)).find()) {
                    result.add(communes.get(index));
                }
            }
        } catch (IOException e) {
            System.err.println("Could not get single-village communes of " + category + ": " + e);
        }
        System.out.println("REGION " + regionName + ": " + result.size()
                + " single-village commune articles");
        return result;
    }

    private static final Pattern FORMER_SINGLE_VILLAGE_COMMUNE_PATTERN = Pattern.compile(
            "Până în \\d{4},? a (?:format|constituit|fost)\\s+(?:singur\\s+o|o\\s+singur[ăa])\\s+comun",
            Pattern.CASE_INSENSITIVE);

    private static String singleVillageCommuneHistory(Entity village, String oldRaionLink) {
        Long year = firstQualifierYear(village.getBestClaims(P131), P580);
        StringBuilder history = new StringBuilder(" Până în ")
                .append(year != null ? year : 2020L)
                .append(", a format singur o comună");
        if (oldRaionLink != null) {
            history.append(" în ").append(oldRaionLink);
        }
        return history.append('.').toString();
    }

    static String leadBoldName(String text) {
        Matcher matcher = LEAD_BOLD_NAME_PATTERN.matcher(text);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    /**
     * Turns an article about a single-village commune into one about the village: new lead,
     * village infobox type without the commune parameters, and "comuna/comunei X" turned
     * into "satul/satului Y" in the rest of the text.
     */
    static String convertSingleVillageCommuneArticle(String pageText, String newIntro,
            String oldName, String newName) {
        int phraseStart = pageText.indexOf("'''");
        Matcher leadEnd = SINGLE_VILLAGE_COMMUNE_PATTERN.matcher(pageText);
        if (phraseStart < 0 || !leadEnd.find(phraseStart)) {
            return pageText;
        }
        String infobox = pageText.substring(0, phraseStart);
        int infoboxEnd = infoboxTemplateEnd(infobox);
        if (infoboxEnd >= 0) {
            String infoboxText = COMMUNE_INFOBOX_PARAM_PATTERN.matcher(
                    infobox.substring(0, infoboxEnd)).replaceAll("");
            infobox = infoboxText + infobox.substring(infoboxEnd);
        }
        String rest = pageText.substring(leadEnd.end());
        if (oldName != null && newName != null) {
            Matcher communeName = Pattern.compile("\\b([Cc])omun(a|ei)\\s+" + Pattern.quote(oldName)
                    + "(?![\\p{L}])").matcher(rest);
            StringBuilder converted = new StringBuilder();
            while (communeName.find()) {
                String article = "a".equals(communeName.group(2)) ? "atul" : "atului";
                communeName.appendReplacement(converted, Matcher.quoteReplacement(
                        ("C".equals(communeName.group(1)) ? "S" : "s") + article + " " + newName));
            }
            communeName.appendTail(converted);
            rest = converted.toString();
        }
        return insertIntroductionTemplateAfterFirstParagraph(infobox + newIntro + rest,
                infobox.length());
    }

    /**
     * Replaces the commune categories with the village ones: the region and old raion
     * categories become "Sate din ...", "Comune din Ucraina" is dropped.
     */
    private String convertCommuneCategories(String text, String oldName, String newName)
            throws IOException {
        String withoutCountry = text.replaceAll(
                "\\r?\\n?\\[\\[Categorie:Comune din Ucraina(?:\\|[^\\]]*)?\\]\\]", "");
        Matcher matcher = Pattern.compile(
                "\\[\\[Categorie:Comune din (raionul|regiunea) ([^|\\]]+)((?:\\|[^\\]]*)?)\\]\\](\\r?\\n)?")
                .matcher(withoutCountry);
        StringBuilder converted = new StringBuilder();
        while (matcher.find()) {
            String villageCategory = null;
            if ("regiunea".equals(matcher.group(1))) {
                villageCategory = "Categorie:Sate din regiunea " + matcher.group(2);
            } else {
                List<String> candidates = new ArrayList<>(new LinkedHashSet<>(List.of(
                        "Categorie:Sate din raionul " + matcher.group(2),
                        "Categorie:Sate din raionul " + oldSpellingVariant(matcher.group(2)))));
                boolean[] exists = wiki.exists(candidates);
                for (int index = 0; index < candidates.size() && villageCategory == null; index++) {
                    if (exists[index]) {
                        villageCategory = candidates.get(index);
                    }
                }
            }
            String sortKey = matcher.group(3);
            if (oldName != null && newName != null && sortKey.startsWith("|" + oldName)) {
                sortKey = "|" + newName + sortKey.substring(oldName.length() + 1);
            }
            matcher.appendReplacement(converted, villageCategory == null ? ""
                    : Matcher.quoteReplacement("[[" + villageCategory + sortKey + "]]"
                            + (matcher.group(4) != null ? matcher.group(4) : "")));
        }
        matcher.appendTail(converted);
        return converted.toString();
    }

    static String buildMissingSettlementsQuery(String regionQid) {
        StringBuilder types = new StringBuilder();
        for (String typeQid : MISSING_SETTLEMENT_TYPE_QIDS) {
            types.append(" wd:").append(typeQid);
        }
        StringBuilder excludedTypes = new StringBuilder();
        for (String typeQid : MISSING_SETTLEMENT_EXCLUDED_TYPE_QIDS) {
            excludedTypes.append(" wd:").append(typeQid);
        }
        return "SELECT DISTINCT ?item WHERE {\n"
                + "  ?item wdt:P131+ wd:" + regionQid + " ; wdt:P31 ?type ; wdt:P17 wd:Q212 .\n"
                + "  VALUES ?type {" + types + " }\n"
                + "  FILTER NOT EXISTS { ?item wdt:P576 [] }\n"
                + "  FILTER NOT EXISTS { ?item wdt:P31 ?excluded . VALUES ?excluded {"
                + excludedTypes + " } }\n"
                + "  FILTER NOT EXISTS { ?item schema:description ?description ."
                + " FILTER(LANG(?description) = \"uk\" && CONTAINS(LCASE(?description), \"колишн\")) }\n"
                + "  FILTER NOT EXISTS { [] schema:about ?item ;"
                + " schema:isPartOf <https://ro.wikipedia.org/> }\n"
                + "}";
    }

    /**
     * Creates articles for the region's settlements that have a Wikidata item but no
     * rowiki sitelink. Items whose possible titles already hold an unlinked article
     * are only reported, so that existing articles get linked by hand instead of duplicated.
     */
    private void processMissingSettlements(String regionName) {
        missingSettlementsReport.println("REGION " + regionName
                + ": looking for settlements without a rowiki article");
        List<String> qids;
        try {
            qids = findMissingSettlementQids(regionName);
        } catch (IOException | WikibaseException e) {
            missingSettlementsReport.println("ERROR " + regionName + ": " + e.getMessage());
            System.err.println("Could not query missing settlements of " + regionName + ": " + e);
            return;
        }
        missingSettlementsReport.println("REGION " + regionName + ": " + qids.size()
                + " settlements without a rowiki article");
        for (String qid : qids) {
            try {
                processMissingSettlement(qid, regionName);
            } catch (IOException | WikibaseException | RuntimeException e) {
                missingSettlementsReport.println("ERROR " + qid + ": " + e);
                System.err.println("Could not process missing settlement " + qid + ": " + e);
            }
        }
        missingSettlementsReport.println("REGION " + regionName
                + ": missing-settlement processing finished");
    }

    private List<String> findMissingSettlementQids(String regionName)
            throws IOException, WikibaseException {
        String regionTitle = "Regiunea " + regionName;
        Entity region = getWikidataEntityByArticle("rowiki", regionTitle);
        if (region == null) {
            throw new WikibaseException("No Wikidata item for " + regionTitle);
        }
        List<Map<String, Object>> rows =
                dwiki.query(buildMissingSettlementsQuery(normalizeQid(region.getId())));
        Set<String> qids = new LinkedHashSet<>();
        for (Map<String, Object> row : rows) {
            if (row.get("item") instanceof Item item) {
                qids.add(normalizeQid(item.getEnt().getId()));
            }
        }
        return new ArrayList<>(qids);
    }

    private void processMissingSettlement(String qid, String regionName)
            throws IOException, WikibaseException {
        Entity entity = getWikidataEntity(qid);
        if (entity == null) {
            missingSettlementsReport.println("SKIPPED " + qid + ": item not found");
            return;
        }
        if (entity.getSitelinks().get("rowiki") != null) {
            missingSettlementsReport.println("SKIPPED " + qid + ": already linked to "
                    + entity.getSitelinks().get("rowiki").getPageName());
            return;
        }
        SettlementType type = classifySettlement(entity);
        String settlementType = missingSettlementTypePhrase(type);
        if (settlementType == null) {
            missingSettlementsReport.println("SKIPPED " + qid + ": unsupported settlement type");
            return;
        }
        Entity hromada = findHromada(entity);
        if (hromada == null) {
            hromada = findHromadaFromUkWiki(entity);
        }
        Entity raion = findAncestorEntityByLabel(entity, "raion", 3);
        if (raion == null && hromada != null) {
            raion = findAncestorEntityByLabel(hromada, "raion", 2);
        }
        boolean preferRomanian = prefersRomanianNames(regionName, raion);
        String name = trimToNull(resolveSettlementName("", entity, preferRomanian));
        if (name == null) {
            name = trimToNull(resolveSettlementName("", entity, false));
        }
        String hromadaName = computeHromadaLabel(hromada, regionName, preferRomanian);
        String raionName = computeRaionName(raion, regionName);
        if (name == null || hromada == null || hromadaName == null
                || raion == null || raionName == null) {
            missingSettlementsReport.println("SKIPPED " + qid + " (" + entity.getLabels().get("uk")
                    + "): unresolved name=" + name + " hromada=" + hromadaName
                    + " raion=" + raionName);
            return;
        }

        Entity oldRaion = findHistoricalRaion(entity, raion);
        String oldRaionTitle = oldRaion != null && oldRaion.getSitelinks().get("rowiki") != null
                ? oldRaion.getSitelinks().get("rowiki").getPageName() : null;
        String oldRaionName = resolveHistoricalRaionName(oldRaion, preferRomanian);

        List<String> titlesToCheck = new ArrayList<>(new LinkedHashSet<>(possibleExistingTitles(
                name, raionName, oldRaionName, oldRaionTitle)));
        List<String> contextNames = Arrays.asList(raionName, oldRaionName,
                oldRaionShortName(oldRaionTitle), regionName);
        for (String prefixName : new LinkedHashSet<>(List.of(name, oldSpellingVariant(name)))) {
            for (String title : wiki.prefixIndex(prefixName)) {
                if (isTitleForName(title, prefixName) && mentionsAnyName(title, contextNames)
                        && !titlesToCheck.contains(title)) {
                    titlesToCheck.add(title);
                }
            }
        }
        String existingArticle = findExistingArticleAbout(entity, titlesToCheck);
        if (existingArticle != null) {
            missingSettlementsReport.println("SKIPPED " + qid + " (" + name
                    + "): possibly already covered by the unlinked article [[" + existingArticle + "]]");
            return;
        }

        boolean plainNamePreferred = type != SettlementType.VILLAGE && type != SettlementType.HAMLET;
        String title = proposeTitle("", name, raionName, hromada, preferRomanian, plainNamePreferred);
        if (title == null || !isFreeTitle(title, "")) {
            missingSettlementsReport.println("SKIPPED " + qid + " (" + name
                    + "): no free title, last candidate " + title);
            return;
        }
        claimedSettlementTitles.put(title, "new article " + qid);

        String intro = composeNewIntro(name, settlementType, hromada.getId(), hromadaName,
                raion.getId(), raionName, regionName, null, null, false,
                buildOldNamesParameters(entity));
        if (oldRaion != null && oldRaionName != null) {
            intro += " Până în 2020, a făcut parte din "
                    + (oldRaionTitle != null
                            ? "[[" + oldRaionTitle + "|raionul " + oldRaionName + "]]"
                            : "{{Ill-wd|" + oldRaion.getId() + "|3=raionul " + oldRaionName + "}}")
                    + ".";
        }
        List<String> categories = new ArrayList<>();
        categories.add(String.format(regionCategoryPattern(type), regionName));
        String oldRaionCategory = findOldRaionCategory(type, oldRaionTitle);
        if (oldRaionCategory != null) {
            categories.add(oldRaionCategory);
        }
        String articleText = composeMissingSettlementArticle(intro, categories);
        if (type == SettlementType.HAMLET) {
            ensureHamletCategories(categories, missingSettlementsReport);
        }

        missingSettlementsReport.println("-------- " + title + " [" + entity.getId() + "] -------");
        missingSettlementsReport.println(articleText);
        missingSettlementsReport.println();
        if (oldRaionCategory == null) {
            missingSettlementsReport.println("WARNING " + title + ": no old-raion category found"
                    + (oldRaionTitle != null ? " for " + oldRaionTitle : ""));
        }

        if (!shouldApplyChanges()) {
            missingSettlementsReport.println("PROPOSED " + title);
        } else {
            applyArticleChange(title, articleText,
                    "Creare articol despre " + type.singular() + " " + name);
            missingSettlementsReport.println("CREATED " + title);
            linkRowikiArticle(entity, title, missingSettlementsReport);
        }
        updateRomanianLabel(entity, name);
        registerNewHromada(hromada, raion, raionName, entity, name, regionName);
    }

    /**
     * Links a rowiki article to its Wikidata item; in dry runs the link is only proposed.
     * Wikidata refuses the link if the article already belongs to another item.
     */
    void linkRowikiArticle(Entity entity, String title, PrintWriter report) {
        String line = entity.getId() + " -> " + title;
        if (!shouldApplyChanges()) {
            report.println("PROPOSED LINK " + line);
            return;
        }
        try {
            if (!wikidataLoggedIn) {
                loginToWikidata();
            }
            wikidataCache().setSitelink(entity.getId(), "rowiki", title);
            entity.addSitelink(new Sitelink("rowiki", title));
            report.println("LINKED " + line);
        } catch (IOException | WikibaseException e) {
            report.println("SITELINK FAILED " + line + ": " + e.getMessage());
        }
    }

    /**
     * Sets the Romanian Wikidata label to the new name and keeps the previous label as an alias.
     * Nothing is written to Wikidata unless changes are explicitly applied.
     */
    boolean updateRomanianLabel(Entity entity, String newLabel) {
        return updateRomanianLabel(entity, newLabel, null);
    }

    /**
     * Like {@link #updateRomanianLabel(Entity, String)}; if the new label collides with another
     * item having the same label and description, the description is first changed to
     * {@code collisionDescription} and the label is set again.
     */
    boolean updateRomanianLabel(Entity entity, String newLabel, String collisionDescription) {
        if (entity == null || trimToNull(newLabel) == null) {
            return false;
        }
        String oldLabel = trimToNull(entity.getLabels().get("ro"));
        if (newLabel.equals(oldLabel)) {
            return true;
        }
        String line = entity.getId() + ": " + (oldLabel != null ? oldLabel : "(no label)")
                + " --> " + newLabel;
        if (!shouldApplyChanges()) {
            wikidataLabelsReport.println("PROPOSED " + line);
            return false;
        }
        try {
            if (!wikidataLoggedIn) {
                loginToWikidata();
            }
            // Alias first, so that a failure in between never loses the old label.
            if (oldLabel != null) {
                wikidataCache().addAliases(entity.getId(), "ro", List.of(oldLabel));
            }
            try {
                wikidataCache().setLabel(entity.getId(), "ro", newLabel);
            } catch (WikibaseException e) {
                if (!isLabelDescriptionCollision(e) || collisionDescription == null
                        || collisionDescription.equals(entity.getDescriptions().get("ro"))) {
                    throw e;
                }
                wikidataLabelsReport.println("COLLISION " + line + ": " + e.getMessage());
                if (!updateRomanianDescription(entity, collisionDescription)) {
                    throw e;
                }
                wikidataCache().setLabel(entity.getId(), "ro", newLabel);
            }
            wikidataLabelsReport.println("UPDATED " + line);
            return true;
        } catch (IOException | WikibaseException e) {
            wikidataLabelsReport.println("FAILED " + line + ": " + e.getMessage());
            return false;
        }
    }

    static String toHamletCategories(String text) {
        return VILLAGE_CATEGORY_LINK_PATTERN.matcher(text).replaceAll("$1Așezări rurale din ");
    }

    static List<String> hamletCategories(String text) {
        List<String> categories = new ArrayList<>();
        Matcher matcher = HAMLET_CATEGORY_LINK_PATTERN.matcher(text);
        while (matcher.find()) {
            categories.add(matcher.group(1));
        }
        return categories;
    }

    /**
     * Text of a Ukrainian hamlet category, mirroring the village category tree, or null
     * if the title is not one of the known hamlet categories.
     */
    static String hamletCategoryText(String category) {
        String name = category.replaceFirst("^Categorie:", "");
        if (name.equals("Așezări rurale din Ucraina")) {
            return "[[Categorie:Localități din Ucraina după clasificare|Așezare rurală]]";
        }
        if (name.equals("Așezări rurale din Ucraina după regiune")
                || name.equals("Așezări rurale din Ucraina după raion")) {
            return "[[Categorie:Așezări rurale din Ucraina| ]]";
        }
        Matcher matcher = Pattern.compile("^Așezări rurale din regiunea (.+) după raion$").matcher(name);
        if (matcher.matches()) {
            return "[[Categorie:Așezări rurale din regiunea " + matcher.group(1) + "| ]]";
        }
        matcher = Pattern.compile("^Așezări rurale din regiunea (.+)$").matcher(name);
        if (matcher.matches()) {
            return "[[Categorie:Așezări rurale din Ucraina după regiune|" + matcher.group(1) + "]]\n"
                    + "[[Categorie:Regiunea " + matcher.group(1) + "| ]]";
        }
        matcher = Pattern.compile("^Așezări rurale din raionul ([^,]+), (.+)$").matcher(name);
        if (matcher.matches()) {
            String raion = matcher.group(1);
            String region = matcher.group(2);
            return "[[Categorie:Așezări rurale din regiunea " + region + " după raion|" + raion + "]]\n"
                    + "[[Categorie:Așezări rurale din Ucraina după raion|" + raion + ", " + region + "]]\n"
                    + "[[Categorie:Raionul " + raion + ", " + region + "| ]]";
        }
        return null;
    }

    /** Creates the missing hamlet categories among {@code categories}, and their parents. */
    private void ensureHamletCategories(Collection<String> categories, PrintWriter report)
            throws IOException {
        for (String category : categories) {
            String text = hamletCategoryText(category);
            if (text == null || !checkedHamletCategories.add(category)
                    || wiki.exists(Collections.singletonList(category))[0]) {
                continue;
            }
            report.println("-------- " + category + " -------");
            report.println(text);
            report.println(shouldApplyChanges() ? "CREATED " + category : "PROPOSED " + category);
            applyArticleChange(category, text, "Creare categorie");
            ensureHamletCategories(hamletCategories(text), report);
        }
    }

    private static String missingSettlementTypePhrase(SettlementType type) {
        return switch (type) {
            case REGIONAL_CITY, RAIONAL_CITY -> "un oraș";
            case URBAN_SETTLEMENT -> "o așezare de tip urban";
            case VILLAGE -> "un sat";
            case HAMLET -> "o așezare rurală";
            default -> null;
        };
    }

    private static String regionCategoryPattern(SettlementType type) {
        return switch (type) {
            case REGIONAL_CITY -> SETTLEMENT_CATEGORY_PATTERNS[3];
            case RAIONAL_CITY -> SETTLEMENT_CATEGORY_PATTERNS[2];
            case URBAN_SETTLEMENT -> SETTLEMENT_CATEGORY_PATTERNS[1];
            case HAMLET -> SETTLEMENT_CATEGORY_PATTERNS[4];
            default -> SETTLEMENT_CATEGORY_PATTERNS[0];
        };
    }

    static String composeMissingSettlementArticle(String intro, List<String> categories) {
        StringBuilder text = new StringBuilder("{{Infocaseta Așezare}}\n")
                .append(intro).append("\n\n")
                .append(INTRODUCERE_ASEZARE_TEMPLATE).append("\n\n")
                .append("== Note ==\n<references />\n");
        if (!categories.isEmpty()) {
            text.append('\n');
            for (String category : categories) {
                text.append("[[").append(category).append("]]\n");
            }
        }
        return text.toString().stripTrailing();
    }

    /** The pre-2025 spelling, with î instead of â inside words. */
    static String oldSpellingVariant(String name) {
        return name == null ? null : name.replace('â', 'î').replace('Â', 'Î');
    }

    /** "Raionul Horodîșce, Cerkasî" or "Raionul Horodîșce (pre-2020), Cerkasî" to "Horodîșce" */
    static String oldRaionShortName(String oldRaionTitle) {
        if (oldRaionTitle == null) {
            return null;
        }
        return trimToNull(substringBefore(oldRaionTitle, ",")
                .replaceFirst("(?iu)^Raionul\\s+", "")
                .replace("(pre-2020)", ""));
    }

    /** True for "Name", "Name, ..." and "Name (...)" */
    static boolean isTitleForName(String title, String name) {
        return title.equals(name) || title.startsWith(name + ",") || title.startsWith(name + " (");
    }

    /** True if the title mentions any of the names, in either spelling. */
    static boolean mentionsAnyName(String title, List<String> names) {
        String normalizedTitle = oldSpellingVariant(title);
        for (String name : names) {
            if (name != null && normalizedTitle.contains(oldSpellingVariant(name))) {
                return true;
            }
        }
        return false;
    }

    static List<String> possibleExistingTitles(String name, String raionName,
            String oldRaionName, String oldRaionTitle) {
        Set<String> titles = new LinkedHashSet<>();
        List<String> raionNames = new ArrayList<>();
        raionNames.add(raionName);
        raionNames.add(oldRaionName);
        raionNames.add(oldRaionShortName(oldRaionTitle));
        for (String settlementName : List.of(name, oldSpellingVariant(name))) {
            titles.add(settlementName);
            for (String raion : raionNames) {
                if (raion != null) {
                    titles.add(settlementName + ", " + raion);
                    titles.add(settlementName + ", " + oldSpellingVariant(raion));
                }
            }
        }
        return new ArrayList<>(titles);
    }

    /**
     * Returns the first existing page among {@code titles} that is either linked to
     * {@code entity} or not linked to any Wikidata item (and is not a disambiguation page).
     */
    private String findExistingArticleAbout(Entity entity, List<String> titles)
            throws IOException {
        boolean[] exists = wiki.exists(titles);
        for (int index = 0; index < titles.size(); index++) {
            if (!exists[index]) {
                continue;
            }
            String resolved = resolveRedirect(titles.get(index));
            Entity linked;
            try {
                linked = getWikidataEntityByArticle("rowiki", resolved);
            } catch (WikibaseException e) {
                linked = null;
            }
            if (linked != null) {
                if (normalizeQid(linked.getId()).equals(normalizeQid(entity.getId()))) {
                    return resolved;
                }
                continue;
            }
            List<String> texts = wiki.getPageText(Collections.singletonList(resolved));
            String text = defaultString(texts != null && !texts.isEmpty() ? texts.get(0) : null);
            if (!DISAMBIGUATION_TEMPLATE_PATTERN.matcher(text).find()) {
                return resolved;
            }
        }
        return null;
    }

    private Entity findHistoricalRaion(Entity settlement, Entity newRaion)
            throws IOException, WikibaseException {
        Set<Claim> claims = settlement.getClaims(P131);
        if (claims == null) {
            return null;
        }
        for (Claim claim : claims) {
            if (!(claim.getValue() instanceof Item parent)
                    || normalizeQid(parent.getEnt().getId()).equals(normalizeQid(newRaion.getId()))) {
                continue;
            }
            Entity parentEntity = getWikidataEntity(parent.getEnt());
            if (isPre2020Raion(parentEntity)) {
                return parentEntity;
            }
            Entity oldRaion = findFormerRaion(parentEntity, 2);
            if (oldRaion != null) {
                return oldRaion;
            }
        }
        return null;
    }

    /** Former district, or a raion item that was dissolved or created before the 2020 reform */
    private static boolean isPre2020Raion(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (isFormerDistrict(entity)) {
            return true;
        }
        Set<Claim> instanceOf = entity.getBestClaims(P31);
        boolean isRaion = instanceOf != null && instanceOf.stream()
                .anyMatch(claim -> claim.getValue() instanceof Item item
                        && RAION_QID.equals(normalizeQid(item.getEnt().getId())));
        if (!isRaion) {
            return false;
        }
        Set<Claim> dissolved = entity.getBestClaims(P576);
        return (dissolved != null && !dissolved.isEmpty()) || !wasEstablishedFrom2020(entity);
    }

    private String findOldRaionCategory(SettlementType type, String oldRaionTitle)
            throws IOException {
        String shortName = oldRaionShortName(oldRaionTitle);
        if (shortName == null) {
            return null;
        }
        String regionSuffix = oldRaionTitle.contains(",")
                ? oldRaionTitle.substring(oldRaionTitle.indexOf(',')) : "";
        String prefix = switch (type) {
            case VILLAGE, HAMLET -> "Categorie:Sate din raionul ";
            case URBAN_SETTLEMENT -> "Categorie:Așezări de tip urban din raionul ";
            default -> "Categorie:Orașe din raionul ";
        };
        List<String> candidates = new ArrayList<>(new LinkedHashSet<>(List.of(
                prefix + shortName + regionSuffix,
                prefix + oldSpellingVariant(shortName) + regionSuffix)));
        boolean[] exists = wiki.exists(candidates);
        for (int index = 0; index < candidates.size(); index++) {
            if (exists[index]) {
                // hamlet categories follow the spelling of the sibling village category
                return type == SettlementType.HAMLET
                        ? candidates.get(index).replaceFirst("^Categorie:Sate din ", "Categorie:Așezări rurale din ")
                        : candidates.get(index);
            }
        }
        return null;
    }

    /**
     * Picks the first free title among, in order: the plain name (only for cities and
     * urban-type settlements), "name, raion", and "name (hromada capital), raion".
     * A title is free if it does not exist or merely redirects to the current page.
     * If none is free, the last candidate is returned (the caller flags it as EXISTS).
     * Returns null if there is no candidate.
     */
    private String proposeTitle(String pageName, String settlementName, String raionName,
            Entity hromadaEntity, boolean preferRomanian, boolean plainNamePreferred) throws IOException {
        String last = null;
        if (plainNamePreferred) {
            if (isFreeTitle(settlementName, pageName)) {
                return settlementName;
            }
            last = settlementName;
        }
        if (raionName == null) {
            return last;
        }
        String withRaion = settlementName + ", " + raionName;
        if (isFreeTitle(withRaion, pageName)) {
            return withRaion;
        }
        last = withRaion;
        String hromadaCapitalName = findHromadaCapitalName(hromadaEntity, preferRomanian);
        if (hromadaCapitalName != null) {
            last = settlementName + " (" + hromadaCapitalName + "), " + raionName;
        }
        return last;
    }

    private boolean isFreeTitle(String title, String pageName) throws IOException {
        if (ambiguousSettlementTitles.contains(title)) {
            return false;
        }
        String claimant = claimedSettlementTitles.get(title);
        if (claimant != null && !claimant.equals(pageName)) {
            return false;
        }
        return title.equals(pageName)
                || !wiki.exists(Collections.singletonList(title))[0]
                || redirectsTo(title, pageName);
    }

    /** A settlement article that may be renamed; the hromada-disambiguated title is computed lazily. */
    record SettlementTitleCandidate(String pageName, String name, String raionName,
            boolean urban, java.util.function.Supplier<String> hromadaTitle, SettlementPlace place) {
        String raionTitle() {
            return raionName == null ? null : name + ", " + raionName;
        }
    }

    /** Where a settlement lies, as needed for the disambiguation pages. */
    record SettlementPlace(String regionName, String raionQid, String hromadaQid, String hromadaName) {}

    /** Chosen titles by page, and the settlements sharing each ambiguous "Name, Raion" title. */
    record SettlementTitlePlan(Map<String, String> titles,
            Map<String, List<SettlementTitleCandidate>> ambiguous) {}

    @FunctionalInterface
    interface TitleAvailability {
        boolean isFree(String title, String pageName) throws IOException;
    }

    /**
     * Chooses titles for all the settlements of a region at once, so that the outcome does not
     * depend on the processing order and dry runs propose the same titles as live runs.
     * Cities and urban-type settlements get their plain name when it is free and not wanted by
     * another one of them. When several settlements would get the same "Name, Raion" title,
     * none of them is privileged: all get "Name (hromada capital), Raion", unless exactly one of
     * them is urban, in which case that one keeps "Name, Raion".
     */
    static SettlementTitlePlan planSettlementTitles(Collection<SettlementTitleCandidate> candidates,
            TitleAvailability availability) throws IOException {
        Map<String, String> titles = new LinkedHashMap<>();
        Map<String, List<SettlementTitleCandidate>> ambiguous = new LinkedHashMap<>();
        Map<String, Long> urbanNameCounts = candidates.stream().filter(SettlementTitleCandidate::urban)
                .collect(java.util.stream.Collectors.groupingBy(SettlementTitleCandidate::name,
                        java.util.stream.Collectors.counting()));
        Map<String, List<SettlementTitleCandidate>> byRaionTitle = new LinkedHashMap<>();
        for (SettlementTitleCandidate candidate : candidates) {
            if (candidate.urban() && urbanNameCounts.get(candidate.name()) == 1
                    && availability.isFree(candidate.name(), candidate.pageName())) {
                titles.put(candidate.pageName(), candidate.name());
            } else if (candidate.raionTitle() == null) {
                titles.put(candidate.pageName(), candidate.urban() ? candidate.name() : null);
            } else {
                byRaionTitle.computeIfAbsent(candidate.raionTitle(), key -> new ArrayList<>())
                        .add(candidate);
            }
        }
        for (Map.Entry<String, List<SettlementTitleCandidate>> group : byRaionTitle.entrySet()) {
            List<SettlementTitleCandidate> members = group.getValue();
            List<SettlementTitleCandidate> urbanMembers =
                    members.stream().filter(SettlementTitleCandidate::urban).toList();
            SettlementTitleCandidate privileged = members.size() == 1 ? members.get(0)
                    : urbanMembers.size() == 1 ? urbanMembers.get(0) : null;
            for (SettlementTitleCandidate member : members) {
                String title = group.getKey();
                if (member != privileged || !availability.isFree(title, member.pageName())) {
                    String hromadaTitle = member.hromadaTitle().get();
                    title = hromadaTitle != null ? hromadaTitle : title;
                }
                titles.put(member.pageName(), title);
            }
            if (privileged == null) {
                ambiguous.put(group.getKey(), members);
            }
        }
        return new SettlementTitlePlan(titles, ambiguous);
    }

    private String hromadaDisambiguatedTitle(String settlementName, String raionName,
            Entity hromadaEntity) {
        String capital = raionName == null ? null : findHromadaCapitalName(hromadaEntity, false);
        return capital == null ? null : settlementName + " (" + capital + "), " + raionName;
    }

    /** Plans the titles of the settlements queued for renaming in the current region. */
    private SettlementTitlePlan planPendingSettlementTitles() throws IOException {
        Collection<SettlementTitleCandidate> candidates = pendingSettlementRenames.values();
        pendingSettlementRenames = new LinkedHashMap<>();
        SettlementTitlePlan plan = planSettlementTitles(candidates, this::isFreeTitle);
        ambiguousSettlementTitles.addAll(plan.ambiguous().keySet());
        return plan;
    }

    /**
     * Reports, and in live mode performs, the planned renames of the region's settlements. A title
     * wanted by several pages (e.g. same name and hromada capital) or taken by another page
     * is flagged and the page is not moved.
     */
    private void renamePendingSettlements(SettlementTitlePlan plan) throws IOException {
        Map<String, Long> titleCounts = plan.titles().values().stream().filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.groupingBy(title -> title,
                        java.util.stream.Collectors.counting()));
        Map<String, String> currentTitles = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : plan.titles().entrySet()) {
            String pageName = entry.getKey();
            String title = entry.getValue();
            if (title == null || title.equals(pageName)) {
                continue;
            }
            String line = pageName + " --> " + title;
            if (titleCounts.get(title) > 1) {
                renamingsReport.println(line + " DUPLICATE");
            } else if (!isFreeTitle(title, pageName)) {
                renamingsReport.println(line + " EXISTS");
            } else {
                renamingsReport.println(line);
                claimedSettlementTitles.put(title, pageName);
                try {
                    applyArticleMove(pageName, title, "Actualizare denumire");
                    currentTitles.put(pageName, title);
                } catch (IOException e) {
                    System.err.println("Could not move " + pageName + " to " + title + ": " + e);
                }
            }
        }
        for (Map.Entry<String, List<SettlementTitleCandidate>> entry : plan.ambiguous().entrySet()) {
            try {
                createSettlementDisambiguation(entry.getKey(), entry.getValue(), currentTitles);
            } catch (IOException e) {
                System.err.println("Could not create disambiguation page " + entry.getKey() + ": " + e);
            }
        }
    }

    record DisambiguationEntry(String title, String name, String hromadaQid, String hromadaName) {}

    /**
     * Writes (in live mode) the disambiguation page for settlements sharing a "Name, Raion"
     * title. The page may replace a redirect (e.g. one left behind by a move) but never an
     * article, nor a disambiguation page that already exists.
     */
    private void createSettlementDisambiguation(String title, List<SettlementTitleCandidate> members,
            Map<String, String> currentTitles) throws IOException {
        List<DisambiguationEntry> entries = new ArrayList<>();
        for (SettlementTitleCandidate member : members) {
            String target = currentTitles.getOrDefault(member.pageName(), member.pageName());
            if (target.equals(title)) {
                renamingsReport.println("DISAMBIGUATION SKIPPED " + title
                        + ": the title still holds the article [[" + member.pageName() + "]]");
                return;
            }
            SettlementPlace place = member.place();
            entries.add(new DisambiguationEntry(target, member.name(),
                    place != null ? place.hromadaQid() : null, place != null ? place.hromadaName() : null));
        }
        if (wiki.exists(Collections.singletonList(title))[0]) {
            boolean movedAway = currentTitles.containsKey(title);
            if (!movedAway && resolveRedirect(title).equals(title)) {
                String text = fetchPageText(title);
                renamingsReport.println((DISAMBIGUATION_TEMPLATE_PATTERN.matcher(text).find()
                        ? "DISAMBIGUATION EXISTS " : "DISAMBIGUATION SKIPPED (existing article) ")
                        + title);
                return;
            }
        }
        SettlementPlace place = members.stream().map(SettlementTitleCandidate::place)
                .filter(Objects::nonNull).findFirst().orElse(new SettlementPlace(null, null, null, null));
        String text = settlementDisambiguationText(members.get(0).name(),
                place.raionQid(), members.get(0).raionName(), place.regionName(), entries);
        renamingsReport.println("DISAMBIGUATION " + title);
        renamingsReport.println(text);
        applyArticleChange(title, text, "Pagină de dezambiguizare pentru localitățile "
                + members.get(0).name() + " din raionul " + members.get(0).raionName());
    }

    static String settlementDisambiguationText(String name, String raionQid, String raionName,
            String regionName, List<DisambiguationEntry> entries) {
        StringBuilder text = new StringBuilder("În ");
        text.append(raionQid != null
                ? "{{Ill-wd|" + raionQid + "|3=raionul " + raionName + "}}"
                : "raionul " + raionName);
        if (regionName != null) {
            text.append(" din [[regiunea ").append(regionName).append("]]");
        }
        text.append(", [[Ucraina]], există mai multe localități cu numele '''")
                .append(name).append("''':\n");
        entries.stream()
                .sorted(Comparator.comparing(DisambiguationEntry::hromadaName,
                        Comparator.nullsLast(ROMANIAN_COLLATOR::compare)))
                .forEach(entry -> {
                    text.append("* [[").append(entry.title()).append('|').append(entry.name()).append("]]");
                    if (entry.hromadaName() != null) {
                        text.append(", ").append(entry.hromadaQid() != null
                                ? "{{Ill-wd|" + entry.hromadaQid() + "|3=" + entry.hromadaName() + "}}"
                                : entry.hromadaName());
                    }
                    text.append('\n');
                });
        return text.append("\n{{Dezambiguizare}}").toString();
    }

    /** P31 includes Q4100864 = "urban-type settlement" */
    private boolean isUrbanTypeSettlement(Entity entity) {
        if (entity == null) {
            return false;
        }
        Set<Claim> p31Claims = entity.getBestClaims(P31);
        if (p31Claims != null) {
            for (Claim claim : p31Claims) {
                if (claim.getValue() instanceof Item item
                        && URBAN_TYPE_SETTLEMENT_QID.equals(normalizeQid(item.getEnt().getId()))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** True if the existing page {@code title} resolves (via redirect) to {@code targetPage}. */
    private boolean redirectsTo(String title, String targetPage) throws IOException {
        List<String> resolved = wiki.resolveRedirects(Collections.singletonList(title));
        return resolved != null && !resolved.isEmpty() && targetPage.equals(resolved.get(0));
    }

    /**
     * Parses the infobox template at the start of the article's intro, if any.
     */
    private WikiTemplate parseLeadingInfobox(String intro) {
        int templateStart = intro.indexOf("{{");
        if (templateStart < 0) {
            return null;
        }
        ParseResult<WikiTemplate> parseResult =
                new WikiTemplateParser().parse(intro.substring(templateStart));
        return parseResult != null ? parseResult.getIdentifiedPart() : null;
    }

    /**
     * Assembles the new article text: the kept infobox (minus geographical coordinates
     * and the image), the new intro sentence, {{Introducere așezare}}, then any text the
     * original article had beyond its intro (sections, categories, etc.), left untouched.
     */
    private String composeNewArticleText(WikiTemplate infobox, String newIntro, String restOfArticle) {
        StringBuilder sb = new StringBuilder();
        if (infobox != null) {
            for (String param : INFOBOX_PARAMS_TO_REMOVE) {
                infobox.removeParam(param);
            }
            sb.append(infobox).append("\n\n");
        }
        sb.append(newIntro).append("\n\n").append(INTRODUCERE_ASEZARE_TEMPLATE);
        if (!restOfArticle.isEmpty()) {
            sb.append('\n').append(restOfArticle);
        }
        return sb.toString();
    }

    /**
     * Builds a link string for the admin links report.
     * Returns [[Article title]] if a rowiki article exists, or {{ill-wd|QID}} if not.
     */
    private String buildAdminLink(Entity entity, String prefix, String cleanName) {
        if (entity == null || cleanName == null) {
            return "?";
        }
        Sitelink roSitelink = entity.getSitelinks().get("rowiki");
        String displayName = prefix != null ? prefix + " " + cleanName : cleanName;
        if (roSitelink != null) {
            return LinkUtils.createLink(roSitelink.getPageName(), displayName);
        }
        return "{{Ill-wd|" + entity.getId() + "|3=" + displayName + "}}";
    }

    private String composeNewIntro(String settlementName, String settlementType,
            String hromadaQid, String hromadaName,
            String raionQid, String raionName,
            String regionName,
            String oldCommuneLink, String oldRaionLink, boolean wasOldResidence,
            String oldNames) {

        StringBuilder sb = new StringBuilder();
        sb.append("'''").append(settlementName).append("'''");
        if (oldNames != null) {
            sb.append(" {{Paranteză|{{în limbi locale}}|").append(oldNames).append("}}");
        } else {
            sb.append(" ({{în limbi locale}})");
        }
        sb.append(" este ").append(settlementType).append(" din ");

        // Hromada
        if (hromadaQid != null && hromadaName != null) {
            sb.append("{{Ill-wd|").append(hromadaQid).append("|3=").append(hromadaName).append("}}");
        } else {
            sb.append("<!-- comunitate teritorială necunoscută -->");
        }
        sb.append(", ");

        // New raion
        if (raionQid != null && raionName != null) {
            sb.append("{{Ill-wd|").append(raionQid).append("|3=raionul ").append(raionName).append("}}");
        } else {
            sb.append("<!-- raion necunoscut -->");
        }
        sb.append(", ");

        // Region and country
        sb.append("[[regiunea ").append(regionName).append("]], [[Ucraina]].");

        if (oldCommuneLink != null || oldRaionLink != null) {
            if (wasOldResidence) {
                sb.append(" Până în 2017, a fost reședința ");
            } else {
                sb.append(" Până în 2017, a făcut parte din ");
            }
            if (oldCommuneLink != null) {
                sb.append(oldCommuneLink);
                if (oldRaionLink != null) {
                    sb.append(", ").append(oldRaionLink);
                }
            } else {
                sb.append(oldRaionLink);
            }
            sb.append(".");
        }

        return sb.toString();
    }

    /** A "Până în 2017, a făcut parte din ..." / "a fost reședința ..." sentence at the start of the text. */
    private static final Pattern HISTORY_SENTENCE_PATTERN = Pattern.compile(
            "^[ \\t]*Până în \\d{4}, a (?:făcut parte din|fost reședința) [^\\n]*?\\.(?=\\s|$)");

    static String replaceInitialAdministrativePhrase(String pageText, String newPhrase) {
        int phraseStart = pageText.indexOf("'''");
        if (phraseStart < 0) {
            return pageText;
        }
        int countryEnd = pageText.indexOf("[[Ucraina]].", phraseStart);
        if (countryEnd < 0) {
            return pageText;
        }
        String followingText = pageText.substring(countryEnd + "[[Ucraina]].".length());
        if (newPhrase.contains(" Până în ")) {
            followingText = HISTORY_SENTENCE_PATTERN.matcher(followingText).replaceFirst("");
        }
        String articleWithNewPhrase = pageText.substring(0, phraseStart) + newPhrase
                + followingText;
        return insertIntroductionTemplateAfterFirstParagraph(articleWithNewPhrase, phraseStart);
    }

    static String insertIntroductionTemplateAfterFirstParagraph(String pageText, int phraseStart) {
        String articleWithoutTemplate = pageText.replace(INTRODUCERE_ASEZARE_TEMPLATE, "");
        int sectionStart = articleWithoutTemplate.indexOf("\n==", phraseStart);
        int paragraphEnd = articleWithoutTemplate.indexOf("\n\n", phraseStart);
        int insertionPoint;
        if (paragraphEnd < 0) {
            insertionPoint = sectionStart;
        } else if (sectionStart < 0) {
            insertionPoint = paragraphEnd;
        } else {
            insertionPoint = Math.min(paragraphEnd, sectionStart);
        }
        if (insertionPoint < 0) {
            insertionPoint = articleWithoutTemplate.length();
        }
        String before = articleWithoutTemplate.substring(0, insertionPoint)
                .replaceAll("[\\r\\n]+$", "");
        String after = articleWithoutTemplate.substring(insertionPoint)
                .replaceFirst("^(?:\\r?\\n)+", "");
        return before + "\n\n" + INTRODUCERE_ASEZARE_TEMPLATE + "\n\n" + after;
    }

    /**
     * Removes the {@code tip_asezare} and {@code nume} parameters from the settlement infobox and, when the
     * infobox comes after the lead, moves it right before the lead.
     */
    static String normalizeInfobox(String text) {
        return normalizeInfobox(text, false);
    }

    /** As {@link #normalizeInfobox(String)}; also drops {@code nume} when it is on Wikidata. */
    static String normalizeInfobox(String text, boolean removeName) {
        int start = text.indexOf("{{Infocaseta Așezare");
        int end = infoboxTemplateEnd(text);
        if (start < 0 || end < 0) {
            return text;
        }
        String infobox = INFOBOX_TIP_ASEZARE_PATTERN.matcher(text.substring(start, end)).replaceAll("");
        if (removeName) {
            infobox = INFOBOX_NUME_PATTERN.matcher(infobox).replaceAll("");
        }
        int bold = text.indexOf("'''");
        if (bold < 0 || bold > start) {
            return text.substring(0, start) + infobox + text.substring(end);
        }
        int leadStart = text.lastIndexOf('\n', bold) + 1;
        String between = text.substring(leadStart, start);
        String after = text.substring(end);
        String separator = between.substring(between.stripTrailing().length())
                + after.substring(0, after.length() - after.stripLeading().length());
        separator = separator.contains("\n\n") ? "\n\n" : separator.contains("\n") ? "\n" : "";
        String remaining = after.stripLeading();
        return text.substring(0, leadStart) + infobox + "\n" + between.stripTrailing()
                + (remaining.isEmpty() ? "\n" : separator + remaining);
    }

    /**
     * Ukrainian native name of a settlement, not transliterated: the Ukrainian P1448 value if it is
     * the only one or the preferred one, else the Ukrainian label, else the ukwiki title up to the
     * first bracket or comma.
     */
    static String ukrainianNativeName(Entity entity) {
        if (entity == null) {
            return null;
        }
        List<Claim> ukrainianNames = Optional.ofNullable(entity.getClaims(P1448))
                .orElse(Collections.emptySet()).stream()
                .filter(claim -> claim.getRank() != Rank.DEPRECATED
                        && claim.getValue() instanceof LanguageString name
                        && "uk".equals(name.getLanguage())
                        && trimToNull(name.getText()) != null)
                .toList();
        Optional<Claim> officialName = ukrainianNames.size() == 1
                ? Optional.of(ukrainianNames.get(0))
                : ukrainianNames.stream().filter(claim -> claim.getRank() == Rank.PREFERRED).findFirst();
        if (officialName.isPresent()) {
            return ((LanguageString) officialName.get().getValue()).getText().trim();
        }
        String label = trimToNull(entity.getLabels().get("uk"));
        if (label != null) {
            return label;
        }
        Sitelink ukSitelink = entity.getSitelinks().get("ukwiki");
        return ukSitelink != null
                ? trimToNull(ukSitelink.getPageName().replaceFirst("[(,].*$", ""))
                : null;
    }

    /** Sets {@code nume_nativ} in the settlement infobox to {@code {{Nume nativ|uk|name}}}. */
    static String setInfoboxNativeName(String text, String ukrainianName) {
        int start = text.indexOf("{{Infocaseta Așezare");
        int end = infoboxTemplateEnd(text);
        if (ukrainianName == null || start < 0 || end < 0) {
            return text;
        }
        String value = "{{Nume nativ|uk|" + ukrainianName + "}}";
        String infobox = text.substring(start, end);
        Matcher matcher = INFOBOX_NUME_NATIV_PATTERN.matcher(infobox);
        if (matcher.find()) {
            infobox = infobox.substring(0, matcher.start()) + matcher.group(1) + value
                    + matcher.group(2) + infobox.substring(matcher.end());
        } else if (Pattern.compile("\\|[ \\t]*nume_nativ[ \\t]*=").matcher(infobox).find()) {
            return text;
        } else {
            int nameEnd = start + "{{Infocaseta Așezare".length();
            String afterName = text.substring(nameEnd, end);
            infobox = "{{Infocaseta Așezare\n|nume_nativ=" + value
                    + (afterName.startsWith("}}") ? "\n" : "") + afterName;
        }
        return text.substring(0, start) + infobox + text.substring(end);
    }

    static String normalizeExistingArticleLead(String existingText, String generatedText) {
        return normalizeExistingArticleLead(existingText, generatedText, false);
    }

    static String normalizeExistingArticleLead(String existingText, String generatedText,
            boolean removeName) {
        String generatedLead = generatedLeadBlock(generatedText);
        if (generatedLead == null) {
            return existingText;
        }
        existingText = normalizeInfobox(existingText, removeName);
        String withoutIntroductionTemplate =
                existingText.replace(INTRODUCERE_ASEZARE_TEMPLATE, "");
        int infoboxEnd = infoboxTemplateEnd(withoutIntroductionTemplate);
        if (infoboxEnd < 0) {
            String withoutOldLead = removeExistingLeadWithoutInfobox(withoutIntroductionTemplate);
            return "{{Infocaseta Așezare}}\n" + generatedLead
                    + (withoutOldLead.isEmpty() ? "" : "\n\n" + withoutOldLead);
        }
        String prefix = withoutIntroductionTemplate.substring(0, infoboxEnd).stripTrailing();
        int existingLeadStart = skipWhitespace(withoutIntroductionTemplate, infoboxEnd);
        int existingLeadEnd = existingBodyStart(withoutIntroductionTemplate, existingLeadStart);
        String suffix = withoutIntroductionTemplate.substring(existingLeadEnd)
                .replaceFirst("^(?:\\r?\\n)+", "");
        return prefix + "\n" + generatedLead
                + (suffix.isEmpty() ? "" : "\n\n" + suffix);
    }

    private static String generatedLeadBlock(String text) {
        int infoboxEnd = infoboxTemplateEnd(text);
        int templateStart = text.indexOf(INTRODUCERE_ASEZARE_TEMPLATE,
                infoboxEnd >= 0 ? infoboxEnd : 0);
        if (infoboxEnd < 0 || templateStart < 0) {
            String paragraph = leadParagraph(text);
            return paragraph == null ? null : paragraph + "\n" + INTRODUCERE_ASEZARE_TEMPLATE;
        }
        return text.substring(infoboxEnd, templateStart + INTRODUCERE_ASEZARE_TEMPLATE.length())
                .strip();
    }

    private static String removeExistingLeadWithoutInfobox(String text) {
        int boldStart = text.indexOf("'''");
        if (boldStart < 0) {
            return text.strip();
        }
        int bodyStart = existingBodyStart(text, boldStart);
        return text.substring(bodyStart).strip();
    }

    private static int existingBodyStart(String text, int leadStart) {
        int section = text.indexOf("\n==", leadStart);
        int blankAfterLead = text.indexOf("\n\n", leadStart);
        int bodyStart = text.length();
        if (section >= 0) {
            bodyStart = section;
        }
        if (blankAfterLead >= 0 && blankAfterLead < bodyStart) {
            bodyStart = blankAfterLead;
        }
        return bodyStart;
    }

    private static int skipWhitespace(String text, int start) {
        while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        return start;
    }

    private static int infoboxTemplateEnd(String text) {
        int start = text.indexOf("{{Infocaseta Așezare");
        if (start < 0) {
            return -1;
        }
        int depth = 0;
        for (int index = start; index < text.length() - 1; index++) {
            String pair = text.substring(index, index + 2);
            if ("{{".equals(pair)) {
                depth++;
                index++;
            } else if ("}}".equals(pair)) {
                if (--depth == 0) {
                    return index + 2;
                }
                index++;
            }
        }
        return -1;
    }

    private static String leadParagraph(String text) {
        int start = text.indexOf("'''");
        if (start < 0) {
            return null;
        }
        int end = leadParagraphEnd(text, start);
        return text.substring(start, end).replaceFirst("(?:\\r?\\n)+$", "");
    }

    private static int leadParagraphEnd(String text, int start) {
        int blankLine = text.indexOf("\n\n", start);
        int section = text.indexOf("\n==", start);
        int template = text.indexOf("\n" + INTRODUCERE_ASEZARE_TEMPLATE, start);
        int end = text.length();
        for (int candidate : new int[] {blankLine, section, template}) {
            if (candidate >= 0 && candidate < end) {
                end = candidate;
            }
        }
        return end;
    }

    /**
     * Resolves the settlement's display name/title. Where {@link #prefersRomanianNames} holds,
     * the existing Romanian Wikidata label (i.e. the pre-2020-reform name) is kept;
     * elsewhere the Ukrainian label is transliterated instead, per the new naming convention.
     */
    /** Ukrainian village/settlement/city council, i.e. a pre-2020 commune */
    private static final Pattern UKRAINIAN_COUNCIL_SUFFIX_PATTERN =
            Pattern.compile("(?iu)\\s+(?:сільська|селищна|міська)\\s+рада$");

    static boolean isOldCommuneItem(Entity entity) {
        String ukrainianLabel = entity != null ? trimToNull(entity.getLabels().get("uk")) : null;
        return ukrainianLabel != null
                && UKRAINIAN_COUNCIL_SUFFIX_PATTERN.matcher(ukrainianLabel).find();
    }

    /**
     * Romanian label of an old commune: the name derived from its eponym or capital, else the
     * transliterated Ukrainian label without the council type words.
     */
    String resolveOldCommuneLabel(Entity commune) {
        String computed = computeHistoricalUnitName(commune, false);
        if (computed != null) {
            return computed;
        }
        String ukrainianLabel = trimToNull(commune.getLabels().get("uk"));
        if (ukrainianLabel == null) {
            return null;
        }
        String name = UKRAINIAN_COUNCIL_SUFFIX_PATTERN
                .matcher(substringBefore(ukrainianLabel, ",").trim()).replaceFirst("");
        return trimToNull(transliterationService.transliterate(name, "uk"));
    }

    private String resolveSettlementName(String pageName, Entity wdEntity, boolean useExistingRoName) {
        String fallback = substringBefore(pageName, ",").trim();
        if (wdEntity == null) {
            return fallback;
        }
        if (useExistingRoName) {
            String roLabel = wdEntity.getLabels().get("ro");
            return roLabel != null ? roLabel : fallback;
        }
        String ukLabel = wdEntity.getLabels().get("uk");
        if (ukLabel != null) {
            return transliterationService.transliterate(substringBefore(ukLabel, ",").trim(), "uk");
        }
        String roLabel = wdEntity.getLabels().get("ro");
        return roLabel != null ? roLabel : fallback;
    }

    /**
     * Builds positional {{Paranteză}} parameters from historical Ukrainian P1448
     * statements when a preferred current name is also present.
     */
    private String buildOldNamesParameters(Entity entity) {
        if (entity == null) {
            return null;
        }
        Set<Claim> officialNameClaims = entity.getClaims(P1448);
        if (officialNameClaims == null) {
            return null;
        }

        List<Claim> ukrainianClaims = officialNameClaims.stream()
                .filter(claim -> claim.getValue() instanceof LanguageString name
                        && "uk".equals(name.getLanguage()))
                .sorted(Comparator.comparing(claim ->
                        ((LanguageString) claim.getValue()).getText()))
                .toList();
        if (ukrainianClaims.size() < 2
                || ukrainianClaims.stream().noneMatch(claim -> claim.getRank() == Rank.PREFERRED)) {
            return null;
        }
        Set<String> currentNames = ukrainianClaims.stream()
                .filter(claim -> claim.getRank() == Rank.PREFERRED)
                .map(claim -> ((LanguageString) claim.getValue()).getText())
                .map(String::trim)
                .collect(java.util.stream.Collectors.toSet());

        List<String> datedParameters = new ArrayList<>();
        Set<String> undatedNames = new LinkedHashSet<>();
        for (Claim claim : ukrainianClaims) {
            if (claim.getRank() != Rank.NORMAL) {
                continue;
            }
            String oldName = ((LanguageString) claim.getValue()).getText();
            if (currentNames.contains(oldName.trim())) {
                continue;
            }
            Set<Snak> endTimeQualifiers = claim.getQualifiers().get(P582);
            if (endTimeQualifiers == null || endTimeQualifiers.isEmpty()) {
                undatedNames.add(formatHistoricalName(oldName));
                continue;
            }
            for (Snak qualifier : endTimeQualifiers) {
                if (qualifier.getData() instanceof Time endTime) {
                    datedParameters.add("până în " + endTime.getYear() + ", "
                            + formatHistoricalName(oldName));
                }
            }
        }
        Collections.sort(datedParameters);

        List<String> parameters = new ArrayList<>(datedParameters);
        if (!undatedNames.isEmpty()) {
            parameters.add("în trecut, " + String.join(", ", undatedNames));
        }
        return parameters.isEmpty() ? null : String.join("|", parameters);
    }

    private static String formatHistoricalName(String oldName) {
        return "în {{langx|uk|" + oldName + "}}, transliterat {{Transliterează|"
                + oldName + "|uk}}";
    }

    private static String getPreferredUkrainianNames(Entity entity) {
        if (entity == null) {
            return "";
        }
        Set<Claim> officialNameClaims = entity.getClaims(P1448);
        if (officialNameClaims == null) {
            return "";
        }
        return officialNameClaims.stream()
                .filter(claim -> claim.getRank() == Rank.PREFERRED
                        && claim.getValue() instanceof LanguageString name
                        && "uk".equals(name.getLanguage()))
                .map(claim -> ((LanguageString) claim.getValue()).getText())
                .distinct()
                .sorted()
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private String transliterateReportNames(String names) {
        if (names == null || names.isEmpty()) {
            return "";
        }
        return java.util.Arrays.stream(names.split(", "))
                .map(name -> transliterationService.transliterate(name, "uk"))
                .collect(java.util.stream.Collectors.joining(", "));
    }

    /**
     * Resolves a raion name from P138 or its capital outside areas with Romanian names.
     * Those areas keep their existing Romanian name and are checked for internal î.
     */
    String computeRaionName(Entity raionEntity, String regionName) {
        if (raionEntity == null) {
            return null;
        }
        String existingName = extractCleanName(raionEntity, "raion");
        if (isFormerDistrict(raionEntity)) {
            String romanianName = extractCleanRomanianName(raionEntity, "raion");
            return romanianName != null ? romanianName : existingName;
        }
        if (prefersRomanianNames(regionName, raionEntity)) {
            String romanianName = extractCleanRomanianName(raionEntity, "raion");
            logRaionWithInteriorCircumflex(raionEntity, regionName, romanianName);
            return existingName;
        }

        String calculatedName = findRaionNamingName(raionEntity, false);
        if (calculatedName == null) {
            calculatedName = currentOfficialUkrainianRaionName(raionEntity);
        }
        if (calculatedName == null) {
            calculatedName = transliterateRaionLabel(raionEntity);
        }
        if (calculatedName == null) {
            return existingName;
        }

        String transliteratedRaionName = transliterateRaionLabel(raionEntity);
        if (transliteratedRaionName != null
                && haveDifferentThreeLetterPrefix(transliteratedRaionName, calculatedName)
                && loggedRaionMismatches.add(raionEntity.getId())) {
            raionMismatchReport.println(raionEntity.getId()
                    + " (" + regionName + "): raion name=\"" + transliteratedRaionName
                    + "\" vs calculated name=\"" + calculatedName + "\"");
        }
        return calculatedName;
    }

    String currentOfficialUkrainianRaionName(Entity raionEntity) {
        if (raionEntity == null) {
            return null;
        }
        Set<Claim> officialNames = raionEntity.getClaims(P1448);
        String officialName = officialNames == null ? null : officialNames.stream()
                .filter(claim -> claim.getValue() instanceof LanguageString name
                        && "uk".equals(name.getLanguage()))
                .filter(claim -> !claim.getQualifiers().containsKey(P582))
                .sorted(Comparator.comparing(Claim::getRank).reversed())
                .map(claim -> ((LanguageString) claim.getValue()).getText())
                .findFirst()
                .orElse(null);
        if (officialName == null) {
            return null;
        }
        String cleanName = substringBefore(officialName, ",").trim()
                .replaceFirst("(?iu)^район\\s+", "")
                .replaceFirst("(?iu)\\s+район$", "");
        return trimToNull(transliterationService.transliterate(cleanName, "uk"));
    }

    private String findRaionNamingName(Entity raionEntity, boolean preferRomanian) {
        Set<Claim> namedAfterClaims = raionEntity.getBestClaims(P138);
        if (namedAfterClaims != null) {
            for (Claim claim : namedAfterClaims) {
                if (!(claim.getValue() instanceof Item namedAfterItem)) {
                    continue;
                }
                try {
                    Entity namingEntity = getWikidataEntity(namedAfterItem.getEnt());
                    String name = resolveEntityDisplayName(namingEntity, preferRomanian);
                    if (name != null) {
                        return name;
                    }
                } catch (Exception e) {
                    System.err.println("  Could not fetch P138 (named after) value for raion "
                            + raionEntity.getId() + ": " + e.getMessage());
                }
            }
        }
        return findHromadaCapitalName(raionEntity, preferRomanian);
    }

    private String transliterateRaionLabel(Entity raionEntity) {
        String ukLabel = raionEntity.getLabels().get("uk");
        if (ukLabel == null) {
            return null;
        }
        String cleaned = substringBefore(ukLabel, ",").trim();
        String lower = cleaned.toLowerCase();
        if (lower.startsWith("район ")) {
            cleaned = cleaned.substring("район ".length());
        } else if (lower.endsWith(" район")) {
            cleaned = cleaned.substring(0, cleaned.length() - " район".length());
        }
        return trimToNull(transliterationService.transliterate(cleaned, "uk"));
    }

    private static String extractCleanRomanianName(Entity entity, String keyword) {
        String label = entity != null ? entity.getLabels().get("ro") : null;
        if (label == null) {
            return null;
        }
        String cleaned = label.replaceFirst("(?i)^\\S*" + keyword + "\\S*\\s+", "");
        cleaned = cleaned.replaceFirst("(?i)\\s+\\S*" + keyword + "\\S*$", "");
        return trimToNull(substringBefore(cleaned, ",").trim());
    }

    private void logRaionWithInteriorCircumflex(Entity raionEntity, String regionName, String raionName) {
        if (raionName == null || !raionName.toLowerCase().contains("î")
                || loggedRaionInteriorCircumflex.contains(raionEntity.getId())) {
            return;
        }
        String lower = raionName.toLowerCase();
        boolean interior = false;
        for (int index = 1; index < lower.length() - 1; index++) {
            if (lower.charAt(index) == 'î') {
                interior = true;
                break;
            }
        }
        if (interior && loggedRaionInteriorCircumflex.add(raionEntity.getId())) {
            raionMismatchReport.println(raionEntity.getId()
                    + " (" + regionName + "): Romanian raion name has interior î=\"" + raionName + "\"");
        }
    }

    private static boolean haveDifferentThreeLetterPrefix(String first, String second) {
        return first.length() >= 3 && second.length() >= 3
                && !first.substring(0, 3).equalsIgnoreCase(second.substring(0, 3));
    }

    /**
     * Extracts a clean name from an entity label by removing a keyword prefix/suffix.
     * E.g., "Hromada Ivanivka" -> "Ivanivka", "Raionul Berezivka" -> "Berezivka".
     */
    private String extractCleanName(Entity entity, String keyword) {
        if (entity == null) {
            return null;
        }
        String label = entity.getLabels().get("ro");
        boolean needsTranslit = false;
        if (label == null) {
            label = entity.getLabels().get("uk");
            needsTranslit = true;
        }
        if (label == null) {
            return null;
        }
        // Remove keyword prefix (e.g. "Raionul ", "Hromada ")
        String cleaned = label.replaceFirst("(?i)^\\S*" + keyword + "\\S*\\s+", "");
        // Remove keyword suffix (e.g. " hromada")
        cleaned = cleaned.replaceFirst("(?i)\\s+\\S*" + keyword + "\\S*$", "");
        // Strip Wikidata disambiguation suffix (e.g. ", Cerkasî")
        cleaned = substringBefore(cleaned, ",");
        if (needsTranslit) {
            cleaned = transliterationService.transliterate(cleaned, "uk");
        }
        return trimToNull(cleaned);
    }

    /**
     * Extracts a clean name from a hromada entity's own label, stripping any leading
     * "Hromada"/"Comuna"/"Comunitatea" keyword together with an "urbană"/"rurală" type
     * word that may follow it, in either order (e.g. "Hromada urbană Cernăuți",
     * "Comunitatea rurală X" both become just the remaining name).
     */
    private String extractHromadaCleanName(Entity entity) {
        if (entity == null) {
            return null;
        }
        String label = entity.getLabels().get("ro");
        boolean needsTranslit = false;
        if (label == null) {
            label = entity.getLabels().get("uk");
            needsTranslit = true;
        }
        if (label == null) {
            return null;
        }
        String cleaned = substringBefore(label, ",").trim();
        if (!needsTranslit) {
            cleaned = stripHromadaPrefixWords(cleaned);
        }
        if (needsTranslit) {
            cleaned = transliterationService.transliterate(cleaned, "uk");
        }
        return trimToNull(cleaned);
    }

    /**
     * Strips up to two leading words from a hromada Romanian label that are just the
     * "hromada"/"comuna"/"comunitatea" keyword and/or an "urbană"/"rurală" type word.
     */
    private static String stripHromadaPrefixWords(String label) {
        String[] words = label.trim().split("\\s+", -1);
        int idx = 0;
        while (idx < words.length && idx < 2 && isHromadaPrefixWord(words[idx])) {
            idx++;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = idx; i < words.length; i++) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(words[i]);
        }
        return sb.toString();
    }

    private static boolean isHromadaPrefixWord(String word) {
        String lower = word.toLowerCase();
        return lower.startsWith("hromad") || lower.startsWith("comun")
                || lower.equals("urbană") || lower.equals("urbana")
                || lower.equals("rurală") || lower.equals("rurala");
    }

    /**
     * Resolves the display name to use for a naming-source entity (a hromada capital
     * or a P138 "named after" value): where Romanian names are preferred its Romanian
     * label is preferred, elsewhere its Ukrainian label is transliterated instead (its
     * Romanian label, if any, is ignored outside those regions).
     */
    private boolean prefersRomanianNames(String regionName, Entity raionEntity) {
        return prefersRomanianNames(regionName, raionEntity != null
                ? List.of(raionEntity.getId()) : List.of());
    }

    /**
     * Whether existing Romanian names are kept instead of transliterating the Ukrainian ones:
     * everywhere in {@link #RO_NAME_REGIONS}; in {@link #PARTIAL_RO_NAME_REGIONS} only if any
     * of the given new raions is in {@link #RO_NAME_RAION_QIDS} or no raion is known.
     */
    static boolean prefersRomanianNames(String regionName, Collection<String> raionQids) {
        if (RO_NAME_REGIONS.contains(regionName)) {
            return true;
        }
        if (!PARTIAL_RO_NAME_REGIONS.contains(regionName)) {
            return false;
        }
        if (raionQids == null || raionQids.isEmpty()) {
            return true;
        }
        return raionQids.stream().map(UkraineSettlementsUpdater::normalizeQid)
                .anyMatch(RO_NAME_RAION_QIDS::contains);
    }

    private String resolveEntityDisplayName(Entity entity, boolean preferRomanian) {
        if (entity == null) {
            return null;
        }
        if (preferRomanian) {
            String roLabel = entity.getLabels().get("ro");
            if (roLabel != null) {
                return substringBefore(roLabel, ",").trim();
            }
        }
        String ukLabel = entity.getLabels().get("uk");
        if (ukLabel != null) {
            return transliterationService.transliterate(substringBefore(ukLabel, ",").trim(), "uk");
        }
        String roLabel = entity.getLabels().get("ro");
        return roLabel != null ? substringBefore(roLabel, ",").trim() : null;
    }

    /**
     * Computes the hromada label as "hromada <type> <namingName>".
     * The type is determined from the Ukrainian name: селищна -> "de așezare", міська -> "urbană", сільська -> "rurală".
     * The name is derived from a P138 ("named after") claim if present, else the hromada capital (P36).
     * Also writes to the mismatch report if the first 3 chars of the hromada name differ from the naming name.
     */
    private String computeHromadaLabel(Entity hromadaEntity, String regionName,
            boolean preferRomanian) {
        if (hromadaEntity == null) {
            return null;
        }

        // Determine hromada type from Ukrainian label
        String hromadaType = determineHromadaType(hromadaEntity);

        // Find the naming source: P138 ("named after") first, then the capital (P36)
        String namingName = findHromadaNamingName(hromadaEntity, preferRomanian);

        if (namingName == null) {
            // Fallback to extracting name from the hromada label itself
            namingName = extractHromadaCleanName(hromadaEntity);
        }

        if (namingName == null) {
            return null;
        }

        // Mismatch report: compare first 3 letters of hromada name vs naming name
        String hromadaCleanName = extractHromadaCleanName(hromadaEntity);
        if (hromadaCleanName != null && namingName.length() >= 3 && hromadaCleanName.length() >= 3) {
            String hromadaPrefix = hromadaCleanName.substring(0, 3).toLowerCase();
            String namingPrefix = namingName.substring(0, 3).toLowerCase();
            if (!hromadaPrefix.equals(namingPrefix)) {
                hromadaMismatchReport.println(hromadaEntity.getId()
                        + " (" + regionName + "): hromada name=\"" + hromadaCleanName
                        + "\" vs naming name=\"" + namingName + "\"");
            }
        }

        if (hromadaType != null) {
            return "comunitatea teritorială " + hromadaType + " " + namingName;
        }
        return "comunitatea teritorială " + namingName;
    }

    /**
     * Determines the type of hromada from its Ukrainian label.
     */
    private static String determineHromadaType(Entity hromadaEntity) {
        String ukLabel = hromadaEntity.getLabels().get("uk");
        if (ukLabel == null) {
            return null;
        }
        String lower = ukLabel.toLowerCase();
        if (lower.contains("селищна")) {
            return "de așezare";
        } else if (lower.contains("міська")) {
            return "urbană";
        } else if (lower.contains("сільська")) {
            return "rurală";
        }
        return "";
    }

    /**
     * Finds the name to use for a hromada by first checking its P138 ("named after")
     * claim, falling back to its P36 (capital) claim if no usable name is found there.
     */
    private String findHromadaNamingName(Entity hromadaEntity, boolean preferRomanian) {
        if (hromadaEntity == null) {
            return null;
        }
        Set<Claim> namedAfterClaims = hromadaEntity.getBestClaims(P138);
        if (namedAfterClaims != null) {
            for (Claim claim : namedAfterClaims) {
                if (!(claim.getValue() instanceof Item namedAfterItem)) {
                    continue;
                }
                try {
                    Entity namedAfterEntity = getWikidataEntity(namedAfterItem.getEnt());
                    String resolved = resolveEntityDisplayName(namedAfterEntity, preferRomanian);
                    if (resolved != null) {
                        return resolved;
                    }
                } catch (Exception e) {
                    System.err.println("  Could not fetch P138 (named after) value for hromada "
                            + hromadaEntity.getId() + ": " + e.getMessage());
                }
            }
        }
        return findHromadaCapitalName(hromadaEntity, preferRomanian);
    }

    /**
     * Finds the hromada capital's name by looking up the P36 (capital) claim.
     * Returns the Romanian label of the capital where Romanian names are preferred,
     * or a transliterated Ukrainian label otherwise.
     */
    private String findHromadaCapitalName(Entity hromadaEntity, boolean preferRomanian) {
        if (hromadaEntity == null) {
            return null;
        }
        Set<Claim> p36Claims = hromadaEntity.getBestClaims(P36);
        if (p36Claims == null || p36Claims.isEmpty()) {
            return null;
        }
        for (Claim claim : p36Claims) {
            if (!(claim.getValue() instanceof Item capitalItem)) {
                continue;
            }
            try {
                Entity capitalEntity = getWikidataEntity(capitalItem.getEnt());
                String resolved = resolveEntityDisplayName(capitalEntity, preferRomanian);
                if (resolved != null) {
                    return resolved;
                }
            } catch (Exception e) {
                System.err.println("  Could not fetch hromada capital for "
                        + hromadaEntity.getId() + ": " + e.getMessage());
            }
        }
        return null;
    }

    private static String extractIntro(String pageText) {
        if (pageText == null || pageText.isEmpty()) {
            return "";
        }
        int sectionStart = pageText.indexOf("\n==");
        return sectionStart > 0 ? pageText.substring(0, sectionStart) : pageText;
    }

    /**
     * Returns whatever follows the intro (sections, categories, etc.), or "" if none.
     */
    private static String extractRest(String pageText) {
        if (pageText == null || pageText.isEmpty()) {
            return "";
        }
        int sectionStart = pageText.indexOf("\n==");
        return sectionStart > 0 ? pageText.substring(sectionStart) : "";
    }

    private static String extractMatch(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private void registerOldCommune(String communeLink, String oldRaionLink, Entity villageEntity,
            Entity hromadaEntity, Entity raionEntity, String hromadaName, String villagePageName) {
        String communeTitle = wikilinkTarget(communeLink);
        if (communeTitle == null || villageEntity == null) {
            return;
        }
        OldCommuneData commune = oldCommunes.computeIfAbsent(communeTitle, OldCommuneData::new);
        commune.villages.put(villagePageName, villageEntity);
        if (commune.oldRaionTitle == null) {
            commune.oldRaionTitle = wikilinkTarget(oldRaionLink);
        }
        if (hromadaEntity != null && hromadaName != null) {
            commune.hromadas.put(hromadaEntity.getId(), new HromadaData(hromadaEntity, hromadaName));
        }
        if (raionEntity != null) {
            commune.raionIds.add(normalizeQid(raionEntity.getId()));
        }
    }

    private void processOldCommunes(String regionName) {
        String startMessage = "REGION " + regionName + ": processing "
                + oldCommunes.size() + " old-commune candidates";
        System.out.println(startMessage);
        oldCommunesReport.println(startMessage);
        for (OldCommuneData commune : oldCommunes.values()) {
            try {
                if (!wiki.exists(Collections.singletonList(commune.title))[0]) {
                    oldCommunesReport.println("SKIPPED " + commune.title
                            + ": no separate commune article");
                    continue;
                }
                processOldCommune(commune, regionName);
            } catch (IOException | WikibaseException e) {
                String message = "ERROR " + commune.title + ": " + e.getMessage();
                System.err.println(message);
                oldCommunesReport.println(message);
            }
        }
        oldCommunesReport.println("REGION " + regionName + ": old-commune processing finished");
    }

    private void processOldCommune(OldCommuneData commune, String regionName)
            throws IOException, WikibaseException {
        String title = resolveRedirect(commune.title);
        if (oldCommuneNameFromTitle(title) == null) {
            oldCommunesReport.println("SKIPPED " + commune.title + ": redirects to " + title);
            return;
        }
        List<String> texts = wiki.getPageText(Collections.singletonList(title));
        String pageText = defaultString(texts != null && !texts.isEmpty() ? texts.get(0) : null);
        if (pageText.isEmpty()) {
            oldCommunesReport.println("SKIPPED " + title + ": article has no text");
            return;
        }

        Entity communeEntity = getWikidataEntityByArticle("rowiki", title);
        Long disestablishedYear = findCommuneDisestablishedYear(communeEntity, commune);
        String oldName = oldCommuneNameFromTitle(title);
        String newName = acceptedHistoricalName(oldName,
                computeHistoricalUnitName(communeEntity,
                        prefersRomanianNames(regionName, commune.raionIds)), title,
                oldCommunesReport);
        String intro = extractIntro(pageText);
        String newIntro = null;
        if (communeEntity == null || disestablishedYear == null || commune.hromadas.isEmpty()) {
            String message = "SKIPPED " + title + ": incomplete data in " + regionName
                    + " (item=" + (communeEntity != null)
                    + ", year=" + (disestablishedYear != null)
                    + ", hromadas=" + commune.hromadas.size() + ")";
            System.err.println(message);
            oldCommunesReport.println(message);
        } else {
            newIntro = rewriteOldCommuneIntro(pageText, disestablishedYear, commune);
            if (newIntro == null) {
                oldCommunesReport.println("SKIPPED " + title + ": intro format not recognized");
            }
        }
        newIntro = replaceLeadBoldName(newIntro != null ? newIntro : intro,
                newName != null ? newName : oldName);
        String rest = extractRest(pageText);
        String newArticleText = normalizeInfobox(newIntro.equals(intro) ? pageText
                : newIntro + (rest.isEmpty() ? "" : "\n" + rest));
        if (newArticleText.equals(pageText)) {
            oldCommunesReport.println("UNCHANGED " + title);
        } else {
            applyArticleChange(
                    title,
                    newArticleText,
                    "Actualizare comună desființată și repartizarea localităților");

            System.out.println("=== " + title + " (old commune) ===");
            System.out.println(newArticleText);
            System.out.println();

            textChangesReport.println("-------- " + title + " [old commune] -------");
            textChangesReport.println(unifiedDiff(title, pageText, newArticleText));
            textChangesReport.println();
            oldCommunesReport.println("-------- " + title + " -------");
            oldCommunesReport.println(unifiedDiff(title, pageText, newArticleText));
            oldCommunesReport.println();
        }

        String oldRaionName = commune.oldRaionTitle != null
                ? historicalRaionNameFromTitle(commune.oldRaionTitle) : null;
        String newRaionName = resolveOldRaionNewName(commune.oldRaionTitle, regionName,
                commune.raionIds);
        moveHistoricalArticle(title,
                renameOldCommuneTitle(title, newName, oldRaionName, newRaionName),
                oldCommunesReport);
    }

    private void registerOldRaion(String oldRaionLink, Entity settlementEntity,
            Entity newRaionEntity, String newRaionName) throws IOException, WikibaseException {
        String title = wikilinkTarget(oldRaionLink);
        if (title == null || newRaionEntity == null || newRaionName == null
                || isFormerDistrict(newRaionEntity)) {
            return;
        }
        OldRaionData oldRaion = oldRaions.computeIfAbsent(title, OldRaionData::new);
        oldRaion.successors.put(newRaionEntity.getId(),
                new RaionSuccessor(newRaionEntity, newRaionName));
        if (settlementEntity == null) {
            return;
        }
        Set<Claim> administrativeClaims = settlementEntity.getClaims(P131);
        if (administrativeClaims == null) {
            return;
        }
        for (Claim claim : administrativeClaims) {
            if (!(claim.getValue() instanceof Item historicalParent)
                    || !claim.getQualifiers().containsKey(P582)
                    || normalizeQid(historicalParent.getEnt().getId())
                            .equals(normalizeQid(newRaionEntity.getId()))) {
                continue;
            }
            Entity oldRaionEntity = findFormerRaion(
                    getWikidataEntity(historicalParent.getEnt()), 3);
            if (oldRaionEntity != null) {
                oldRaion.historicalEntityIds.add(oldRaionEntity.getId());
            }
        }
    }

    private void registerNewHromada(Entity hromadaEntity, Entity raionEntity, String raionName,
            Entity settlementEntity, String settlementName, String regionName) {
            if (hromadaEntity == null || raionEntity == null || raionName == null) {
                return;
            }
            NewHromadaData hromada = newHromadas.computeIfAbsent(hromadaEntity.getId(),
                    ignored -> new NewHromadaData(
                            hromadaEntity, raionEntity, raionName, regionName));
            if (settlementEntity != null && settlementName != null) {
                hromada.settlements.put(settlementEntity.getId(),
                        new HromadaSettlement(settlementEntity, settlementName));
            }
        }

    private void registerNewRaion(Entity raionEntity, String raionName, String regionName,
            Entity settlementEntity) throws IOException, WikibaseException {
        if (raionEntity == null || raionName == null
                || isFormerDistrict(raionEntity)
                || !wasEstablishedFrom2020(raionEntity)) {
            return;
        }
        NewRaionData raion = newRaions.computeIfAbsent(normalizeQid(raionEntity.getId()),
                ignored -> new NewRaionData(raionEntity, raionName, regionName));
        if (settlementEntity == null) {
            return;
        }
        Set<Claim> administrativeClaims = settlementEntity.getClaims(P131);
        if (administrativeClaims == null) {
            return;
        }
        for (Claim claim : administrativeClaims) {
            if (!(claim.getValue() instanceof Item historicalParent)
                    || !claim.getQualifiers().containsKey(P582)
                    || normalizeQid(historicalParent.getEnt().getId())
                            .equals(normalizeQid(raionEntity.getId()))) {
                continue;
            }
            Entity oldRaionEntity = findFormerRaion(
                    getWikidataEntity(historicalParent.getEnt()), 3);
            if (oldRaionEntity != null) {
                raion.oldRaionIds.add(normalizeQid(oldRaionEntity.getId()));
            }
        }
    }

    private Entity findFormerRaion(Entity entity, int maxDepth)
            throws IOException, WikibaseException {
        if (entity == null || maxDepth < 0) {
            return null;
        }
        if (isFormerDistrict(entity)) {
            return entity;
        }
        if (maxDepth == 0) {
            return null;
        }
        Set<Claim> parentClaims = entity.getBestClaims(P131);
        if (parentClaims == null) {
            return null;
        }
        for (Claim parentClaim : parentClaims) {
            if (parentClaim.getValue() instanceof Item parentItem) {
                Entity result = findFormerRaion(
                        getWikidataEntity(parentItem.getEnt()), maxDepth - 1);
                if (result != null) {
                    return result;
                }
            }
        }
        return null;
    }

    private static boolean wasEstablishedFrom2020(Entity raion) {
        Long inceptionYear = firstQualifierYear(raion.getBestClaims(P571), null);
        return inceptionYear == null || inceptionYear >= 2020;
    }

    private void processNewRaions(String regionName) {
        collectOldRaionsForNewRaions();
        String startMessage = "REGION " + regionName + ": processing "
                + newRaions.size() + " new-raion candidates";
        System.out.println(startMessage);
        newRaionsReport.println(startMessage);
        for (NewRaionData raion : newRaions.values()) {
            try {
                processNewRaion(raion);
            } catch (IOException | WikibaseException e) {
                String message = "ERROR " + raion.entity.getId() + ": " + e.getMessage();
                System.err.println(message);
                newRaionsReport.println(message);
            }
        }
        newRaionsReport.println("REGION " + regionName + ": new-raion processing finished");
    }

    private void collectOldRaionsForNewRaions() {
        for (OldRaionData oldRaion : oldRaions.values()) {
            for (RaionSuccessor successor : oldRaion.successors.values()) {
                NewRaionData newRaion = newRaions.get(normalizeQid(successor.entity().getId()));
                if (newRaion == null) {
                    continue;
                }
                Set<String> validatedOldRaionIds = oldRaion.historicalEntityIds.stream()
                        .map(UkraineSettlementsUpdater::normalizeQid)
                        .filter(newRaion.oldRaionIds::contains)
                        .collect(java.util.stream.Collectors.toSet());
                newRaion.oldRaionIds.addAll(validatedOldRaionIds);
            }
        }
    }

    private void processNewRaion(NewRaionData raion)
            throws IOException, WikibaseException {
        String title = "Raionul " + raion.name + ", " + raion.regionName;
        boolean nameOnWikidata = updateNewRaionWikidata(raion);
        String articleText = buildNewRaionArticle(raion);
        Sitelink existingSitelink = raion.entity.getSitelinks().get("rowiki");
        if (existingSitelink != null) {
            normalizeExistingNewRaion(existingSitelink.getPageName(), articleText, raion, nameOnWikidata);
            return;
        }
        String categoryTitle = "Categorie:Raioane din regiunea " + raion.regionName;
        boolean categoryExists = wiki.exists(Collections.singletonList(categoryTitle))[0];
        String categoryText = "[[Categorie:Raioane din Ucraina după regiune|"
                + raion.regionName + "]]\n"
                + "[[Categorie:Regiunea " + raion.regionName + "]]";
        boolean titleExists = wiki.exists(Collections.singletonList(title))[0];
        if (titleExists && isOwnUnlinkedArticle(title)) {
            // An article created by an earlier run that was never linked to the raion item
            normalizeExistingNewRaion(title, articleText, raion, nameOnWikidata);
            linkRowikiArticle(raion.entity, title, newRaionsReport);
            return;
        }

        newRaionsReport.println("-------- " + title + " [" + raion.entity.getId() + "] -------");
        newRaionsReport.println(articleText);
        if (!categoryExists) {
            newRaionsReport.println("-------- " + categoryTitle + " -------");
            newRaionsReport.println(categoryText);
        }
        if (titleExists) {
            String historicalTitle = historicalRaionTitle(title);
            newRaionsReport.println("MOVE " + title + " -> "
                    + historicalTitle + " before article creation");
            renamingsReport.println(title + " --> " + historicalTitle);
        }
        newRaionsReport.println();

        if (shouldApplyChanges()) {
            if (!categoryExists) {
                applyArticleChange(categoryTitle, categoryText, "Creare categorie");
            }
            if (titleExists) {
                applyArticleMove(title, historicalRaionTitle(title),
                        "Pentru a face loc articolului raionului nou");
            }
            applyArticleChange(title, articleText,
                    "Creare articol despre raionul " + raion.name + ", Ucraina");
            newRaionsReport.println("CREATED " + title);
            linkRowikiArticle(raion.entity, title, newRaionsReport);
        } else {
            newRaionsReport.println("PROPOSED " + title);
        }
    }

    /** Whether the page is not linked to any Wikidata item and was created by the bot's account. */
    private boolean isOwnUnlinkedArticle(String title) throws IOException, WikibaseException {
        if (getWikidataEntityByArticle("rowiki", title) != null) {
            return false;
        }
        Wiki.User currentUser = wiki.getCurrentUser();
        Wiki.Revision firstRevision = currentUser != null ? wiki.getFirstRevision(title) : null;
        return firstRevision != null
                && currentUser.getUsername().equals(firstRevision.getUser());
    }

    /** Sets the Romanian Wikidata label and description of a new raion. */
    private boolean updateNewRaionWikidata(NewRaionData raion) {
        updateRomanianDescription(raion.entity,
                "raion în regiunea " + raion.regionName + ", Ucraina, înființat în 2020");
        return updateRomanianLabel(raion.entity, "raionul " + raion.name);
    }

    /**
     * Sets the Romanian Wikidata description; nothing is written unless changes are applied.
     * Returns true if the description was written or was already equal.
     */
    boolean updateRomanianDescription(Entity entity, String description) {
        return updateRomanianDescription(entity, description, null);
    }

    /**
     * Like {@link #updateRomanianDescription(Entity, String)}, falling back to
     * {@code collisionDescription} when another item already has the same label and description.
     */
    boolean updateRomanianDescription(Entity entity, String description,
            String collisionDescription) {
        if (entity == null || trimToNull(description) == null) {
            return false;
        }
        String oldDescription = trimToNull(entity.getDescriptions().get("ro"));
        if (description.equals(oldDescription)) {
            return true;
        }
        String line = entity.getId() + " description: "
                + (oldDescription != null ? oldDescription : "(none)") + " --> " + description;
        if (!shouldApplyChanges()) {
            wikidataLabelsReport.println("PROPOSED " + line);
            return false;
        }
        try {
            if (!wikidataLoggedIn) {
                loginToWikidata();
            }
            wikidataCache().setDescription(entity.getId(), "ro", description);
            entity.addDescription("ro", description);
            wikidataLabelsReport.println("UPDATED " + line);
            return true;
        } catch (IOException | WikibaseException e) {
            if (e instanceof WikibaseException && isLabelDescriptionCollision(e)
                    && collisionDescription != null && !collisionDescription.equals(description)) {
                wikidataLabelsReport.println("COLLISION " + line + ": " + e.getMessage());
                return updateRomanianDescription(entity, collisionDescription, null);
            }
            wikidataLabelsReport.println("FAILED " + line + ": " + e.getMessage());
            return false;
        }
    }

    /** Wikidata refuses two items with the same label and description in a language. */
    static boolean isLabelDescriptionCollision(Exception e) {
        String message = e.getMessage();
        return message != null && message.contains("already has label")
                && message.contains("same description");
    }

    /**
     * Romanian description of a settlement item, e.g. "sat în raionul Uman, regiunea Cerkasî,
     * Ucraina"; with a hromada: "sat în comunitatea teritorială rurală Babanka, raionul Uman, …".
     * Returns null when the raion (or the requested hromada) is unknown.
     */
    static String settlementDescription(String settlementType, String hromadaName,
            String raionName, String regionName) {
        if (trimToNull(settlementType) == null || trimToNull(raionName) == null
                || trimToNull(regionName) == null) {
            return null;
        }
        String type = settlementType.replaceFirst("^(un|o) ", "");
        StringBuilder description = new StringBuilder(type).append(" în ");
        if (hromadaName != null) {
            if (trimToNull(hromadaName) == null) {
                return null;
            }
            description.append(hromadaName).append(", ");
        }
        return description.append("raionul ").append(raionName)
                .append(", regiunea ").append(regionName).append(", Ucraina").toString();
    }

    private void normalizeExistingNewRaion(String title, String generatedArticleText,
            NewRaionData raion, boolean nameOnWikidata) throws IOException {
        List<String> texts = wiki.getPageText(Collections.singletonList(title));
        String pageText = defaultString(texts != null && !texts.isEmpty() ? texts.get(0) : null);
        if (pageText.isEmpty()) {
            newRaionsReport.println("SKIPPED " + title + ": article has no text");
            return;
        }
        String normalized = normalizeExistingArticleLead(pageText, generatedArticleText,
                nameOnWikidata);
        if (normalized.equals(pageText)) {
            newRaionsReport.println("UNCHANGED " + title + " [" + raion.entity.getId() + "]");
            return;
        }
        newRaionsReport.println("-------- " + title + " [" + raion.entity.getId() + "] -------");
        newRaionsReport.println(unifiedDiff(title, pageText, normalized));
        newRaionsReport.println();
        applyArticleChange(title, normalized, "Actualizare introducerea raionului");
        newRaionsReport.println(shouldApplyChanges() ? "UPDATED " + title : "PROPOSED " + title);
    }

    private String buildNewRaionArticle(NewRaionData raion)
            throws IOException, WikibaseException {
        Entity capital = firstClaimedEntity(raion.entity, P36);
        String capitalName = capital != null
                ? resolveEntityDisplayName(capital, prefersRomanianNames(raion.regionName, raion.entity))
                : null;
        String ukrainianName = preferredUkrainianName(raion.entity);
        StringBuilder text = new StringBuilder("{{Infocaseta Așezare}}\n");
        Long inceptionYear = firstQualifierYear(raion.entity.getBestClaims(P571), null);
        String oldRaions = formatOldRaionsForNewArticle(raion);
        text.append("'''").append(raion.name).append("'''");
        if (ukrainianName != null) {
            text.append(" (în {{langx|uk|").append(ukrainianName)
                    .append("|auto-transl=yes}})");
        }
        text.append(" este un raion în [[regiunea ")
                .append(raion.regionName).append("]], [[Ucraina]].");
        if (capital != null && capitalName != null) {
            text.append(" Are reședința la {{Ill-wd|")
                    .append(capital.getId()).append("|3=")
                    .append(capitalName).append("}}.");
        }
        text.append("\nA fost înființat în ")
                .append(inceptionYear != null ? inceptionYear : 2020);
        if (oldRaions != null) {
            text.append(" pe ").append(oldRaions);
        }
        text.append(".");
        text.append("\n{{Introducere așezare}}")
                .append("\n\n== Note ==\n<references/>")
                .append("\n\n{{Ciot-geo-Ucraina}}")
                .append("\n\n[[Categorie:Raioane din regiunea ")
                .append(raion.regionName).append("|").append(raion.name).append("]]");
        return text.toString();
    }

    private String formatOldRaionsForNewArticle(NewRaionData raion)
            throws IOException, WikibaseException {
        List<RaionReference> oldRaions = raion.oldRaionsById.entrySet().stream()
                .filter(entry -> entry.getValue() != null)
                .map(entry -> new RaionReference(entry.getKey(), entry.getValue()))
                .collect(java.util.stream.Collectors.toList());
        for (String id : raion.oldRaionIds) {
            String normalizedId = normalizeQid(id);
            if (raion.oldRaionsById.containsKey(normalizedId)) {
                continue;
            }
            try {
                Entity entity = getWikidataEntity(normalizedId);
                String name = resolveHistoricalRaionName(entity,
                        prefersRomanianNames(raion.regionName, raion.entity));
                if (entity != null && isFormerDistrict(entity) && name != null) {
                    oldRaions.add(new RaionReference(normalizeQid(entity.getId()), name));
                } else {
                    newRaionsReport.println("WARNING " + raion.entity.getId()
                            + ": ignored " + normalizedId
                            + " because it is not P31=Q114072597");
                }
            } catch (IOException | WikibaseException e) {
                newRaionsReport.println("WARNING " + raion.entity.getId()
                        + ": could not resolve former raion " + normalizedId
                        + ": " + e.getMessage());
            }
        }
        if (oldRaions.isEmpty()) {
            return null;
        }
        oldRaions.sort(Comparator.comparing(RaionReference::name, ROMANIAN_COLLATOR));
        String links = joinWithAnd(oldRaions.stream()
                .map(reference -> "{{Ill-wd|" + normalizeQid(reference.qid())
                        + "|3=" + reference.name() + "}}")
                .toList());
        return "teritoriile " + pluralizeRaionIntro(oldRaions.size()) + " " + links;
    }

    static String historicalRaionNameFromTitle(String title) {
        String name = title.replaceFirst("(?i)^Raionul\\s+", "");
        name = name.replaceFirst("\\s+\\(pre-2020\\)", "");
        return substringBefore(name, ",").trim();
    }

    static String pluralizeRaionIntro(int count) {
        return count == 1 ? "fostului raion" : "fostelor raioane";
    }

    String resolveHistoricalRaionName(Entity entity, boolean preferRomanian) {
        if (entity == null) {
            return null;
        }
        String romanian = extractCleanRomanianName(entity, "raion");
        String computed = computeHistoricalUnitName(entity, preferRomanian);
        if (computed != null && (romanian == null || haveSameNameStem(romanian, computed))) {
            return computed;
        }
        if (romanian != null) {
            return romanian;
        }
        String officialName = currentOfficialUkrainianRaionName(entity);
        if (officialName != null) {
            return officialName;
        }
        String ukrainian = entity.getLabels().get("uk");
        if (ukrainian == null) {
            return null;
        }
        return transliterationService.transliterate(
                substringBefore(ukrainian, ",").trim()
                        .replaceFirst("(?iu)^район\\s+", "")
                        .replaceFirst("(?iu)\\s+район$", ""),
                "uk");
    }

    private record RaionReference(String qid, String name) {}

    /**
     * Name of a pre-2020 unit (old raion or old commune), following the new-raion rules: taken
     * from its P138 eponym, else its P36 capital, as that entity was named in
     * {@link #HISTORICAL_NAME_REFERENCE_YEAR}, transliterated. Returns null in
     * areas where existing Romanian names are kept (see {@link #prefersRomanianNames}).
     */
    String computeHistoricalUnitName(Entity unit, boolean preferRomanian) {
        if (unit == null || preferRomanian) {
            return null;
        }
        for (Property property : List.of(P138, P36)) {
            Set<Claim> claims = unit.getBestClaims(property);
            if (claims == null) {
                continue;
            }
            for (Claim claim : claims) {
                if (!(claim.getValue() instanceof Item namingItem)) {
                    continue;
                }
                try {
                    String name = nameAtReferenceYear(getWikidataEntity(namingItem.getEnt()));
                    if (name != null) {
                        return name;
                    }
                } catch (IOException | WikibaseException e) {
                    System.err.println("  Could not fetch " + property.getId() + " value for "
                            + unit.getId() + ": " + e.getMessage());
                }
            }
        }
        return null;
    }

    private String nameAtReferenceYear(Entity entity) {
        if (entity == null) {
            return null;
        }
        String officialName = ukrainianOfficialNameAt(entity, HISTORICAL_NAME_REFERENCE_YEAR);
        if (officialName != null) {
            return trimToNull(transliterationService.transliterate(
                    substringBefore(officialName, ",").trim(), "uk"));
        }
        return resolveEntityDisplayName(entity, false);
    }

    /**
     * Ukrainian P1448 value of a non-deprecated statement whose P580 and P582 qualifiers
     * enclose the given year; preferred-rank statements win over normal-rank ones.
     */
    static String ukrainianOfficialNameAt(Entity entity, long year) {
        Set<Claim> claims = entity.getClaims(P1448);
        if (claims == null) {
            return null;
        }
        return claims.stream()
                .filter(claim -> claim.getRank() != Rank.DEPRECATED)
                .filter(claim -> claim.getValue() instanceof LanguageString name
                        && "uk".equals(name.getLanguage()))
                .filter(claim -> isValidInYear(claim, year))
                .sorted(Comparator.comparing((Claim claim) -> claim.getRank() == Rank.PREFERRED)
                        .reversed())
                .map(claim -> ((LanguageString) claim.getValue()).getText())
                .findFirst()
                .orElse(null);
    }

    /** The end date (P582) is required; a missing start date (P580) counts as open-ended. */
    private static boolean isValidInYear(Claim claim, long year) {
        List<Long> starts = qualifierYears(claim, P580).toList();
        boolean started = starts.isEmpty() || starts.stream().anyMatch(start -> start <= year);
        return started && qualifierYears(claim, P582).anyMatch(end -> end >= year);
    }

    private static java.util.stream.Stream<Long> qualifierYears(Claim claim, Property qualifier) {
        Map<Property, Set<Snak>> qualifiers = claim.getQualifiers();
        Set<Snak> snaks = qualifiers == null ? null : qualifiers.get(qualifier);
        return snaks == null ? java.util.stream.Stream.empty() : snaks.stream()
                .map(Snak::getData)
                .filter(Time.class::isInstance)
                .map(data -> ((Time) data).getYear());
    }

    /**
     * True if both names start with the same three letters, ignoring diacritics and treating
     * î and â alike, so that transliteration-rule changes are not reported as different names.
     */
    static boolean haveSameNameStem(String first, String second) {
        String firstStem = nameStem(first);
        String secondStem = nameStem(second);
        int length = Math.min(3, Math.min(firstStem.length(), secondStem.length()));
        return length > 0 && firstStem.substring(0, length).equals(secondStem.substring(0, length));
    }

    private static String nameStem(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT).replace('â', 'î');
        return java.text.Normalizer.normalize(lower, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
    }

    /**
     * Returns the computed name if it can replace the current one, or null if it is missing or
     * suspiciously different (logged to the given report).
     */
    private static String acceptedHistoricalName(String currentName, String computedName,
            String title, PrintWriter report) {
        if (computedName == null || currentName == null) {
            return null;
        }
        if (!haveSameNameStem(currentName, computedName)) {
            report.println("NAME MISMATCH " + title + ": current=\"" + currentName
                    + "\" vs computed=\"" + computedName + "\"; not renamed");
            return null;
        }
        return computedName;
    }

    static String renameOldRaionTitle(String title, String newName) {
        String oldName = historicalRaionNameFromTitle(title);
        Matcher matcher = Pattern.compile("^(Raionul\\s+)" + Pattern.quote(oldName),
                Pattern.CASE_INSENSITIVE).matcher(title);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(1) + newName + title.substring(matcher.end());
    }

    static String oldCommuneNameFromTitle(String title) {
        Matcher matcher = OLD_COMMUNE_TITLE_PATTERN.matcher(title);
        return matcher.matches() ? matcher.group(2).trim() : null;
    }

    /**
     * Rebuilds an old commune title ("Comuna X, Raion" or "Comuna X, raionul Raion, regiunea R")
     * with the new commune name and/or the new name of its old raion, when provided.
     */
    static String renameOldCommuneTitle(String title, String newName,
            String oldRaionName, String newRaionName) {
        Matcher matcher = OLD_COMMUNE_TITLE_PATTERN.matcher(title);
        if (!matcher.matches()) {
            return null;
        }
        String rest = matcher.group(3);
        if (oldRaionName != null && newRaionName != null) {
            rest = rest.replaceAll("(?<=, |raionul )" + Pattern.quote(oldRaionName) + "(?=,|$)",
                    Matcher.quoteReplacement(newRaionName));
        }
        return matcher.group(1) + (newName != null ? newName : matcher.group(2).trim()) + rest;
    }

    /**
     * Replaces the first bold name of the intro with {@code newName} when it is a different
     * spelling of it. The bold name is read from the text, not from the title, because the
     * title may already have been renamed.
     */
    static String replaceLeadBoldName(String intro, String newName) {
        if (intro == null || newName == null) {
            return intro;
        }
        Matcher matcher = LEAD_BOLD_NAME_PATTERN.matcher(intro);
        if (!matcher.find()) {
            return intro;
        }
        String boldName = matcher.group(1).trim();
        if (boldName.equals(newName) || !haveSameNameStem(boldName, newName)) {
            return intro;
        }
        return intro.substring(0, matcher.start(1)) + newName + intro.substring(matcher.end(1));
    }

    /**
     * Logs a rename of an old raion/commune to the renamings report and performs it when
     * changes are applied, unless the destination is taken by another article.
     */
    private void moveHistoricalArticle(String source, String destination, PrintWriter report)
            throws IOException {
        if (destination == null || destination.equals(source)) {
            return;
        }
        if (!isFreeTitle(destination, source)) {
            renamingsReport.println(source + " --> " + destination + " EXISTS");
            report.println("NOT MOVED " + source + " -> " + destination + ": destination exists");
            return;
        }
        renamingsReport.println(source + " --> " + destination);
        report.println((shouldApplyChanges() ? "MOVED " : "PROPOSED MOVE ")
                + source + " -> " + destination);
        applyArticleMove(source, destination,
                "Actualizare denumire conform regulilor de transliterare");
    }

    /**
     * Name (per {@link #computeHistoricalUnitName}) of the old raion linked as {@code linkedTitle},
     * or null if it cannot be determined. Cached per region.
     */
    private String resolveOldRaionNewName(String linkedTitle, String regionName,
            Collection<String> fallbackRaionIds) throws IOException, WikibaseException {
        if (linkedTitle == null) {
            return null;
        }
        Optional<String> cached = oldRaionNewNames.get(linkedTitle);
        if (cached != null) {
            return cached.orElse(null);
        }
        String articleTitle = findHistoricalRaionArticle(linkedTitle);
        String lookupTitle = articleTitle != null ? articleTitle : linkedTitle;
        OldRaionData oldRaion = oldRaions.get(linkedTitle);
        Entity entity = oldRaion != null
                ? findHistoricalRaionEntity(oldRaion, lookupTitle)
                : getWikidataEntityByArticle("rowiki", lookupTitle);
        Collection<String> raionIds = oldRaion != null && !oldRaion.successors.isEmpty()
                ? oldRaion.successors.keySet() : fallbackRaionIds;
        String newName = acceptedHistoricalName(historicalRaionNameFromTitle(lookupTitle),
                computeHistoricalUnitName(entity, prefersRomanianNames(regionName, raionIds)),
                lookupTitle, oldRaionsReport);
        oldRaionNewNames.put(linkedTitle, Optional.ofNullable(newName));
        return newName;
    }

    static String historicalRaionTitle(String title) {
        int separator = title.indexOf(", ");
        return separator < 0 ? title + " (pre-2020)"
                : title.substring(0, separator) + " (pre-2020)" + title.substring(separator);
    }

        private void processNewHromadas(String regionName) {
            String startMessage = "REGION " + regionName + ": processing "
                    + newHromadas.size() + " new-hromada candidates";
            System.out.println(startMessage);
            hromadasReport.println(startMessage);
            for (NewHromadaData hromada : newHromadas.values()) {
                try {
                    processNewHromada(hromada);
                } catch (IOException | WikibaseException e) {
                    String message = "ERROR " + hromada.entity.getId() + ": " + e.getMessage();
                    System.err.println(message);
                    hromadasReport.println(message);
                }
            }
            hromadasReport.println("REGION " + regionName + ": new-hromada processing finished");
        }

        private void processNewHromada(NewHromadaData hromada)
                throws IOException, WikibaseException {
            String hromadaName = resolveNewHromadaName(hromada.entity,
                    prefersRomanianNames(hromada.regionName, hromada.raion));
            if (hromadaName == null) {
                hromadasReport.println("SKIPPED " + hromada.entity.getId()
                        + ": hromada name unavailable; " + hromadaNameSources(hromada.entity));
                return;
            }
            String articleTitle = "Comunitatea teritorială " + hromadaName + ", " + hromada.raionName;
            updateRomanianDescription(hromada.entity, "comunitate teritorială în raionul "
                    + hromada.raionName + ", regiunea " + hromada.regionName + ", Ucraina");
            updateRomanianLabel(hromada.entity, hromadaName);
            collectHromadaSettlements(hromada);
            String articleText = buildNewHromadaArticle(hromada, hromadaName);
            Sitelink existingSitelink = hromada.entity.getSitelinks().get("rowiki");
            if (existingSitelink != null) {
                String existingTitle = existingSitelink.getPageName();
                if (isRenameableHromadaTitle(existingTitle, articleTitle, hromada.raionName)) {
                    hromadasReport.println("MOVE " + existingTitle + " -> " + articleTitle);
                    renamingsReport.println(existingTitle + " --> " + articleTitle);
                    applyArticleMove(existingTitle, articleTitle,
                            "Denumirea comunității teritoriale după numele localității");
                    if (shouldApplyChanges()) {
                        existingTitle = articleTitle;
                    }
                }
                normalizeExistingNewHromada(existingTitle, articleText, hromada);
                return;
            }
            if (wiki.exists(Collections.singletonList(articleTitle))[0]) {
                normalizeExistingNewHromada(articleTitle, articleText, hromada);
                linkRowikiArticle(hromada.entity, articleTitle, hromadasReport);
                return;
            }
            hromadasReport.println("-------- " + articleTitle + " [" + hromada.entity.getId()
                    + "; " + hromadaNameSources(hromada.entity) + "] -------");
            hromadasReport.println(articleText);
            hromadasReport.println();
            if (shouldApplyChanges()) {
                applyArticleChange(articleTitle, articleText,
                        "Creare articol despre comunitatea teritorială " + hromadaName);
                hromadasReport.println("CREATED " + articleTitle);
                linkRowikiArticle(hromada.entity, articleTitle, hromadasReport);
            } else {
                hromadasReport.println("PROPOSED " + articleTitle);
            }
        }

        private void normalizeExistingNewHromada(String articleTitle, String generatedArticleText,
                NewHromadaData hromada) throws IOException {
            List<String> texts = wiki.getPageText(Collections.singletonList(articleTitle));
            String pageText = defaultString(texts != null && !texts.isEmpty() ? texts.get(0) : null);
            if (pageText.isEmpty()) {
                hromadasReport.println("SKIPPED " + articleTitle + ": article has no text");
                return;
            }
            String normalized = normalizeExistingArticleLead(pageText, generatedArticleText);
            if (normalized.equals(pageText)) {
                hromadasReport.println("UNCHANGED " + articleTitle
                        + " [" + hromada.entity.getId() + "]");
                return;
            }
            hromadasReport.println("-------- " + articleTitle + " ["
                    + hromada.entity.getId() + "] -------");
            hromadasReport.println(unifiedDiff(articleTitle, pageText, normalized));
            hromadasReport.println();
            applyArticleChange(articleTitle, normalized,
                    "Actualizare introducerea comunității teritoriale");
            hromadasReport.println(shouldApplyChanges()
                    ? "UPDATED " + articleTitle : "PROPOSED " + articleTitle);
        }

        /**
         * Resolves the hromada name: its Romanian label, else the transliterated name of its
         * eponym (P138) or capital (P36). Where Romanian names are preferred and the hromada is
         * named after one of its settlements, that settlement's Romanian name is used instead,
         * also replacing a Romanian label that merely copies the transliterated name.
         */
        String resolveNewHromadaName(Entity hromadaEntity, boolean preferRomanian)
                throws IOException, WikibaseException {
            String romanianLabel = hromadaEntity.getLabels().get("ro");
            String labelName = romanianLabel != null && !looksLikeRaionLabel(romanianLabel)
                    ? extractHromadaProperName(romanianLabel) : null;
            Entity namingEntity = firstClaimedEntity(hromadaEntity, P138);
            if (namingEntity == null) {
                namingEntity = firstClaimedEntity(hromadaEntity, P36);
            }
            String transliterated = namingEntity != null
                    ? preferredUkrainianNameTransliterated(namingEntity) : null;
            if (preferRomanian && namingEntity != null
                    && isHromadaSettlement(hromadaEntity, namingEntity)) {
                String romanianName = resolveEntityDisplayName(namingEntity, true);
                if (romanianName != null && (labelName == null
                        || labelName.equalsIgnoreCase(transliterated)
                        || labelName.equalsIgnoreCase(romanianName))) {
                    return romanianName;
                }
            }
            return labelName != null ? labelName : transliterated;
        }

        /**
         * Whether an article titled in the bot's "Comunitatea teritorială X, Raion" pattern should
         * be moved to the newly resolved title: only if the destination is free or a redirect.
         */
        private boolean isRenameableHromadaTitle(String existingTitle, String articleTitle,
                String raionName) throws IOException {
            if (existingTitle.equals(articleTitle)
                    || !existingTitle.startsWith("Comunitatea teritorială ")
                    || !existingTitle.endsWith(", " + raionName)) {
                return false;
            }
            return !wiki.exists(Collections.singletonList(articleTitle))[0]
                    || !resolveRedirect(articleTitle).equals(articleTitle);
        }

        /** Whether the entity is the hromada's capital (P36) or one of its settlements (P1383). */
        private boolean isHromadaSettlement(Entity hromadaEntity, Entity entity) {
            return Stream.of(hromadaEntity.getBestClaims(P36), hromadaEntity.getClaims(P1383))
                    .filter(Objects::nonNull)
                    .flatMap(Set::stream)
                    .anyMatch(claim -> claim.getValue() instanceof Item item
                            && entity.getId().equals(item.getEnt().getId()));
        }

        static boolean looksLikeRaionLabel(String label) {
            return label != null && Pattern.compile("(?iu)\\braion(?:ul)?\\b")
                    .matcher(label).find();
        }

        private Entity firstClaimedEntity(Entity entity, Property property)
                throws IOException, WikibaseException {
            Set<Claim> claims = entity.getBestClaims(property);
            if (claims == null) {
                return null;
            }
            for (Claim claim : claims) {
                if (claim.getValue() instanceof Item item) {
                    return getWikidataEntity(item.getEnt());
                }
            }
            return null;
        }

        private String preferredUkrainianNameTransliterated(Entity entity) {
            String ukrainianName = entity.getLabels().get("uk");
            if (ukrainianName == null) {
                Set<Claim> officialNames = entity.getClaims(P1448);
                ukrainianName = officialNames == null ? null : officialNames.stream()
                    .filter(claim -> claim.getValue() instanceof LanguageString name
                            && "uk".equals(name.getLanguage()))
                    .sorted(Comparator.comparing(Claim::getRank).reversed())
                    .map(claim -> ((LanguageString) claim.getValue()).getText())
                    .findFirst()
                    .orElse(null);
            }
            return ukrainianName == null ? null
                    : transliterationService.transliterate(substringBefore(ukrainianName, ",").trim(), "uk");
        }

        private String hromadaNameSources(Entity hromadaEntity)
                throws IOException, WikibaseException {
            StringBuilder sources = new StringBuilder("ro-label=")
                    .append(hromadaEntity.getLabels().get("ro"));
            Entity namedAfter = firstClaimedEntity(hromadaEntity, P138);
            if (namedAfter != null) {
                sources.append("; P138=").append(namedAfter.getId())
                        .append(" uk-label=").append(namedAfter.getLabels().get("uk"));
            }
            Entity capital = firstClaimedEntity(hromadaEntity, P36);
            if (capital != null) {
                sources.append("; P36=").append(capital.getId())
                        .append(" uk-label=").append(capital.getLabels().get("uk"));
            }
            return sources.toString();
        }

        private void collectHromadaSettlements(NewHromadaData hromada)
                throws IOException, WikibaseException {
            Set<Claim> claims = hromada.entity.getClaims(P1383);
            if (claims == null) {
                return;
            }
            for (Claim claim : claims) {
                if (!(claim.getValue() instanceof Item item)
                        || hromada.settlements.containsKey(item.getEnt().getId())) {
                    continue;
                }
                Entity settlement = getWikidataEntity(item.getEnt());
                if (settlement != null) {
                    String name = resolveEntityDisplayName(settlement,
                            prefersRomanianNames(hromada.regionName, hromada.raion));
                    if (name != null) {
                        hromada.settlements.put(settlement.getId(),
                                new HromadaSettlement(settlement, name));
                    }
                }
            }
        }

        private String buildNewHromadaArticle(NewHromadaData hromada, String hromadaName) {
            HromadaComposition composition = buildHromadaComposition(hromada);
            StringBuilder text = new StringBuilder("{{Infocaseta Așezare}}\n");
            text.append("'''").append(hromadaName).append("''' ");
            String ukrainianName = preferredUkrainianName(hromada.entity);
            if (ukrainianName != null) {
                text.append("(în {{langx|uk|").append(ukrainianName)
                        .append("|auto-transl=yes}}) ");
            }
            text.append("este o ")
                    .append("{{Ill-wd|Q104841013|3=comunitate teritorială}} în ")
            .append("{{Ill-wd|").append(hromada.raion.getId())
            .append("|3=raionul ").append(hromada.raionName).append("}}, ")
                    .append("[[regiunea ").append(hromada.regionName)
                    .append("]], [[Ucraina]].\n")
                    .append("{{Introducere așezare}}\n\n")
                    .append("Ea cuprinde ")
                    .append(composition.summary()).append(".\n");
            for (String detailParagraph : composition.detailParagraphs()) {
                text.append('\n').append(detailParagraph);
            }
            text.append("\n\n")
                    .append("[[Categorie:Comunități teritoriale din raionul ")
                    .append(hromada.raionName).append(", ")
                    .append(hromada.regionName).append("]]");
            return text.toString();
        }

        static String preferredUkrainianName(Entity entity) {
            Set<Claim> officialNames = entity.getClaims(P1448);
            if (officialNames != null) {
                String officialName = officialNames.stream()
                        .filter(claim -> claim.getValue() instanceof LanguageString name
                                && "uk".equals(name.getLanguage()))
                        .sorted(Comparator.comparing(Claim::getRank).reversed())
                        .map(claim -> ((LanguageString) claim.getValue()).getText())
                        .findFirst()
                        .orElse(null);
                if (officialName != null) {
                    return officialName;
                }
            }
            return entity.getLabels().get("uk");
        }

        private static HromadaComposition buildHromadaComposition(NewHromadaData hromada) {
            Set<String> capitals = Optional.ofNullable(hromada.entity.getBestClaims(P36))
                    .orElse(Collections.emptySet()).stream()
                    .filter(claim -> claim.getValue() instanceof Item)
                    .map(claim -> normalizeQid(((Item) claim.getValue()).getEnt().getId()))
                    .collect(java.util.stream.Collectors.toSet());
            Map<SettlementType, List<HromadaSettlement>> grouped = new LinkedHashMap<>();
            for (SettlementType type : SettlementType.values()) {
                grouped.put(type, new ArrayList<>());
            }
            hromada.settlements.values().forEach(settlement -> {
                SettlementType type = classifySettlement(settlement.entity());
                if (type != SettlementType.UNKNOWN) {
                    grouped.get(type).add(settlement);
                }
            });

            List<String> summaryParts = new ArrayList<>();
            List<String> detailParagraphs = new ArrayList<>();
            for (SettlementType type : SettlementType.values()) {
                List<HromadaSettlement> settlements = grouped.get(type);
                if (settlements.isEmpty()) {
                    continue;
                }
                settlements.sort((first, second) ->
                        ROMANIAN_COLLATOR.compare(first.name(), second.name()));
                List<String> links = settlements.stream()
                        .map(settlement -> "{{Ill-wd|" + settlement.entity().getId()
                                + "|3=" + settlement.name() + "}}"
                                + (capitals.contains(settlement.entity().getId())
                                        ? " (reședința)" : ""))
                        .toList();
                boolean summarized = (type == SettlementType.VILLAGE
                        || type == SettlementType.HAMLET) && links.size() > 6;
                String label = links.size() == 1 ? type.singular() : type.plural();
                String enumeration = summarized
                        ? links.size() + " " + (type == SettlementType.VILLAGE ? "sate" : "așezări rurale")
                        : joinWithAnd(links);
                summaryParts.add(formatSettlementGroupSummary(
                        type, label, enumeration, summarized));
                if (summarized) {
                    detailParagraphs.add(capitalize(type.plural()) + " comunității teritoriale sunt:\n"
                            + "{{Coloane-start|num=2}}\n* "
                            + String.join("\n* ", links)
                            + "\n{{Coloane-sfârșit}}");
                }
            }
            return new HromadaComposition(joinWithAnd(summaryParts, "; "), detailParagraphs);
        }

        static String formatSettlementGroupSummary(
                SettlementType type, String label, String enumeration, boolean summarized) {
            return summarized ? enumeration : label + " " + enumeration;
        }

        static SettlementType classifySettlement(Entity settlement) {
            Set<String> types = activeInstanceOfIds(settlement);
            if (types.contains(REGIONAL_CITY_QID)) {
                return SettlementType.REGIONAL_CITY;
            }
            if (types.contains(RAIONAL_CITY_QID)) {
                return SettlementType.RAIONAL_CITY;
            }
            if (types.contains(URBAN_SETTLEMENT_QID)
                    || types.contains(URBAN_TYPE_SETTLEMENT_QID)) {
                return SettlementType.URBAN_SETTLEMENT;
            }
            if (types.contains(VILLAGE_QID) || types.contains(GENERIC_VILLAGE_QID)) {
                return SettlementType.VILLAGE;
            }
            return types.stream().anyMatch(HAMLET_TYPE_QIDS::contains)
                    ? SettlementType.HAMLET : SettlementType.UNKNOWN;
        }

        private static Set<String> activeInstanceOfIds(Entity settlement) {
            Set<Claim> claims = settlement.getClaims(P31);
            if (claims == null) {
                return Collections.emptySet();
            }
            return claims.stream()
                    .filter(claim -> !claim.getQualifiers().containsKey(P582))
                    .filter(claim -> claim.getValue() instanceof Item)
                    .map(claim -> normalizeQid(((Item) claim.getValue()).getEnt().getId()))
                    .collect(java.util.stream.Collectors.toSet());
        }

        private static String capitalize(String text) {
            return text.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + text.substring(1);
        }

        private static String joinWithAnd(List<String> values, String separator) {
            if (values.size() < 2) {
                return values.isEmpty() ? "" : values.get(0);
            }
            return String.join(separator, values.subList(0, values.size() - 1))
                    + separator + "și " + values.get(values.size() - 1);
        }

        private record HromadaComposition(String summary, List<String> detailParagraphs) {}

        enum SettlementType {
            REGIONAL_CITY("orașul regional", "orașele regionale"),
            RAIONAL_CITY("orașul raional", "orașele raionale"),
            URBAN_SETTLEMENT("așezarea de tip urban", "așezările de tip urban"),
            VILLAGE("satul", "satele"),
            HAMLET("așezarea rurală", "așezările rurale"),
            UNKNOWN("", "");

            private final String singular;
            private final String plural;

            SettlementType(String singular, String plural) {
                this.singular = singular;
                this.plural = plural;
            }

            private String singular() {
                return singular;
            }

            private String plural() {
                return plural;
            }
        }

        static RuleBasedCollator createRomanianCollator() {
            try {
                return new RuleBasedCollator(ROMANIAN_COLLATION_RULES);
            } catch (ParseException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

    static boolean isFormerDistrict(Entity entity) {
        Set<Claim> instanceOfClaims = entity.getClaims(P31);
        return instanceOfClaims != null && instanceOfClaims.stream()
                .anyMatch(claim -> claim.getValue() instanceof Item item
                        && FORMER_DISTRICT_QID.equals(normalizeQid(item.getEnt().getId())));
    }

    private void processOldRaions(String regionName) {
        String startMessage = "REGION " + regionName + ": processing "
                + oldRaions.size() + " old-raion candidates";
        System.out.println(startMessage);
        oldRaionsReport.println(startMessage);
        for (OldRaionData oldRaion : oldRaions.values()) {
            try {
                processOldRaion(oldRaion, regionName);
            } catch (IOException | WikibaseException e) {
                String message = "ERROR " + oldRaion.title + ": " + e.getMessage();
                System.err.println(message);
                oldRaionsReport.println(message);
            }
        }
        oldRaionsReport.println("REGION " + regionName + ": old-raion processing finished");
    }

    private void processOldRaion(OldRaionData oldRaion, String regionName)
            throws IOException, WikibaseException {
        if (oldRaion.successors.values().stream().noneMatch(
                successor -> !isFormerDistrict(successor.entity()))) {
            oldRaionsReport.println("SKIPPED " + oldRaion.title
                    + ": no valid new-raion successors");
            return;
        }
        String articleTitle = findHistoricalRaionArticle(oldRaion.title);
        if (articleTitle == null) {
            oldRaionsReport.println("SKIPPED " + oldRaion.title
                    + ": no existing historical raion article found");
            return;
        }
        List<String> texts = wiki.getPageText(Collections.singletonList(articleTitle));
        String pageText = defaultString(texts != null && !texts.isEmpty() ? texts.get(0) : null);
        if (pageText.isEmpty()) {
            oldRaionsReport.println("SKIPPED " + articleTitle + ": article has no text");
            return;
        }
        Entity oldEntity = findHistoricalRaionEntity(oldRaion, articleTitle);
        if (oldEntity == null) {
            oldRaionsReport.println("SKIPPED " + articleTitle + ": no Wikidata item");
            return;
        }
        Long disestablishedYear = firstQualifierYear(oldEntity.getBestClaims(P576), null);
        if (disestablishedYear == null) {
            disestablishedYear = 2020L;
            oldRaionsReport.println("DEFAULTED " + articleTitle + ": P576 missing, using 2020");
        }
        String newName = resolveOldRaionNewName(oldRaion.title, regionName, Set.of());

        String intro = extractIntro(pageText);
        String newIntro = rewriteOldRaionIntro(pageText, disestablishedYear, oldRaion);
        if (newIntro == null) {
            oldRaionsReport.println("SKIPPED " + articleTitle + ": intro format not recognized");
        }
        newIntro = replaceLeadBoldName(newIntro != null ? newIntro : intro,
                newName != null ? newName : historicalRaionNameFromTitle(articleTitle));
        String rest = extractRest(pageText);
        String newArticleText = normalizeInfobox(newIntro.equals(intro) ? pageText
                : newIntro + (rest.isEmpty() ? "" : "\n" + rest));
        if (newArticleText.equals(pageText)) {
            oldRaionsReport.println("UNCHANGED " + articleTitle);
        } else {
            applyArticleChange(
                    articleTitle,
                    newArticleText,
                    "Actualizare raion desființat și raioanele succesoare");

            System.out.println("=== " + articleTitle + " (old raion) ===");
            System.out.println(newArticleText);
            System.out.println();

            oldRaionsReport.println("-------- " + articleTitle + " -------");
            oldRaionsReport.println(unifiedDiff(articleTitle, pageText, newArticleText));
            oldRaionsReport.println();
            textChangesReport.println("-------- " + articleTitle + " [old raion] -------");
            textChangesReport.println(unifiedDiff(articleTitle, pageText, newArticleText));
            textChangesReport.println();
        }
        if (newName != null && !newName.equals(historicalRaionNameFromTitle(articleTitle))) {
            moveHistoricalArticle(articleTitle,
                    oldRaionDestinationTitle(articleTitle, newName, oldRaion), oldRaionsReport);
        }
    }

    /**
     * Title of the renamed old raion; it gets the "(pre-2020)" disambiguator when its new name
     * is also the name of a new raion, or when the plain title is taken by another article.
     */
    private String oldRaionDestinationTitle(String articleTitle, String newName,
            OldRaionData oldRaion) throws IOException {
        String destination = renameOldRaionTitle(articleTitle, newName);
        if (destination == null || destination.contains("(pre-2020)")) {
            return destination;
        }
        boolean sharedWithNewRaion = java.util.stream.Stream.concat(
                        oldRaion.successors.values().stream().map(RaionSuccessor::name),
                        newRaions.values().stream().map(raion -> raion.name))
                .anyMatch(newName::equals);
        if (sharedWithNewRaion || !isFreeTitle(destination, articleTitle)) {
            return historicalRaionTitle(destination);
        }
        return destination;
    }

    private void applyArticleChange(String title, String text, String summary) throws IOException {
        if (!shouldApplyChanges()) {
            return;
        }
        try {
            wikiEditWithRetry(title, text, summary);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IOException("Timed out editing " + title, e);
        }
    }

    void applyArticleMove(String source, String destination, String summary)
            throws IOException {
        if (!shouldApplyChanges()) {
            return;
        }
        try {
            // The API refuses to overwrite a redirect that has more than one revision,
            // so delete it first (requires the "delete" right).
            if (wiki.exists(Collections.singletonList(destination))[0]
                    && !resolveRedirect(destination).equals(destination)) {
                wiki.delete(destination, "Pentru a face loc mutării paginii [[" + source + "]]", false);
            }
            wiki.move(source, destination, summary);
        } catch (LoginException e) {
            throw new IOException("Could not move " + source + " to " + destination, e);
        }
    }

    private static boolean shouldApplyChanges() {
        return Boolean.parseBoolean(System.getProperty(APPLY_CHANGES_PROPERTY, "false"));
    }

    private static boolean shouldForceLogin() {
        return Boolean.parseBoolean(System.getProperty(FORCE_LOGIN_PROPERTY, "false"));
    }

    private static boolean shouldLogin() {
        return shouldApplyChanges() || shouldForceLogin();
    }

    private String findHistoricalRaionArticle(String linkedTitle) throws IOException, WikibaseException {
        List<String> candidates = new ArrayList<>();
        if (linkedTitle.contains(", ")) {
            int comma = linkedTitle.indexOf(", ");
            candidates.add(linkedTitle.substring(0, comma) + " (pre-2020)"
                    + linkedTitle.substring(comma));
        }
        candidates.add(linkedTitle);
        boolean[] exists = wiki.exists(candidates);
        for (int index = 0; index < candidates.size(); index++) {
            if (!exists[index]) {
                continue;
            }
            String candidate = candidates.get(index);
            String resolved = resolveRedirect(candidate);
            if (resolved.equals(candidate)) {
                return candidate;
            }
            // Follow redirects left by earlier renames, but never onto a non-historical raion.
            Entity target = getWikidataEntityByArticle("rowiki", resolved);
            if (target != null && (isFormerDistrict(target)
                    || firstQualifierYear(target.getBestClaims(P576), null) != null)) {
                return resolved;
            }
        }
        return null;
    }

    private String resolveRedirect(String title) throws IOException {
        List<String> resolved = wiki.resolveRedirects(Collections.singletonList(title));
        return resolved != null && !resolved.isEmpty() && resolved.get(0) != null
                ? resolved.get(0) : title;
    }

    private Entity findHistoricalRaionEntity(OldRaionData oldRaion, String articleTitle)
            throws IOException, WikibaseException {
        for (String id : oldRaion.historicalEntityIds) {
            Entity entity = getWikidataEntity(id);
            if (entity != null && firstQualifierYear(entity.getBestClaims(P576), null) != null) {
                return entity;
            }
        }
        return getWikidataEntityByArticle("rowiki", articleTitle);
    }

    private static String rewriteOldRaionIntro(String pageText, long disestablishedYear,
            OldRaionData oldRaion) {
        String intro = extractIntro(pageText);
        if (intro.contains(" a fost până în " + disestablishedYear + " un raion")
                && intro.contains("A fost desființat în " + disestablishedYear
                        + ", teritoriul său fiind")) {
            return intro;
        }
        LeadParagraph leadParagraph = findLeadParagraph(intro, "un raion");
        if (leadParagraph == null) {
            return null;
        }
        String firstLine = leadParagraph.text()
                .replace("Reședința sa este", "Reședința sa era")
                .replace("care nu aparține raionului", "care nu aparținea raionului");
        HistoricalName historicalName = parseHistoricalName(firstLine, "un raion");
        if (historicalName == null) {
            return null;
        }
        String firstSentence = historicalName.name() + " (" + historicalName.bracketContent()
                + ") a fost până în " + disestablishedYear + " un raion"
                + historicalName.remainder() + ".";
        String successorPhrase = formatNewRaions(oldRaion.successors.values());
        String continuation = " A fost desființat în " + disestablishedYear
                + ", teritoriul său fiind " + successorTransferPhrase(successorPhrase) + ".";
        String replacement = firstSentence + continuation + historicalName.trailingText();
        return intro.substring(0, leadParagraph.start()) + replacement
                + intro.substring(leadParagraph.end());
    }

    private static String successorTransferPhrase(String formattedSuccessors) {
        if (formattedSuccessors.startsWith("raioanele ")) {
            return "împărțit între " + formattedSuccessors;
        }
        String qidLink = formattedSuccessors.replace("|3=raionul ", "|3=raionul ");
        return "cuprins în " + qidLink;
    }

    private static Long findCommuneDisestablishedYear(Entity communeEntity, OldCommuneData commune) {
        if (communeEntity == null) {
            return null;
        }
        Long direct = firstQualifierYear(communeEntity.getBestClaims(P576), null);
        if (direct != null) {
            return direct;
        }

        for (Entity village : commune.villages.values()) {
            Long endYear = firstQualifierYear(
                    claimsForItem(village.getClaims(P131), communeEntity.getId()), P582);
            if (endYear != null) {
                return endYear;
            }
        }

        Set<String> hromadaIds = commune.hromadas.keySet();
        for (Entity village : commune.villages.values()) {
            Long startYear = firstQualifierYear(village.getBestClaims(P131), P580);
            if (startYear != null) {
                return startYear;
            }
            Long hromadaStartYear = firstQualifierYear(
                    claimsForItems(village.getClaims(P131), hromadaIds), P580);
            if (hromadaStartYear != null) {
                return hromadaStartYear;
            }
        }
        return null;
    }

    private static Set<Claim> claimsForItem(Set<Claim> claims, String itemId) {
        if (claims == null) {
            return Collections.emptySet();
        }
        return claims.stream()
                .filter(claim -> claim.getValue() instanceof Item item
                        && itemId.equals(item.getEnt().getId()))
                .collect(java.util.stream.Collectors.toSet());
    }

    private static Set<Claim> claimsForItems(Set<Claim> claims, Set<String> itemIds) {
        if (claims == null) {
            return Collections.emptySet();
        }
        return claims.stream()
                .filter(claim -> claim.getValue() instanceof Item item
                        && itemIds.contains(item.getEnt().getId()))
                .collect(java.util.stream.Collectors.toSet());
    }

    private static Long firstQualifierYear(Set<Claim> claims, Property qualifierProperty) {
        if (claims == null) {
            return null;
        }
        return claims.stream()
                .flatMap(claim -> qualifierProperty == null
                        ? java.util.stream.Stream.of(claim.getValue())
                        : claim.getQualifiers().getOrDefault(qualifierProperty, Collections.emptySet())
                                .stream().map(Snak::getData))
                .filter(Time.class::isInstance)
                .map(Time.class::cast)
                .map(Time::getYear)
                .sorted()
                .findFirst()
                .orElse(null);
    }

    private static String rewriteOldCommuneIntro(String pageText, long disestablishedYear,
            OldCommuneData commune) {
        String intro = extractIntro(pageText);
        if (intro.contains(" a fost până în " + disestablishedYear + " o comună")
                && intro.contains("După aceea, localitățile componente au fost arondate")) {
            return intro;
        }
        LeadParagraph leadParagraph = findLeadParagraph(intro, "o comună");
        if (leadParagraph == null) {
            return null;
        }
        HistoricalName historicalName = parseHistoricalName(leadParagraph.text(), "o comună");
        if (historicalName == null) {
            return null;
        }
        String continuation = " După aceea, localitățile componente au fost arondate "
                + formatNewHromadas(commune) + ".";
        String firstSentence = historicalName.name() + " (" + historicalName.bracketContent()
                + ") a fost până în " + disestablishedYear + " o comună"
                + historicalName.remainder() + ".";
        String replacement = firstSentence + continuation + historicalName.trailingText();
        return intro.substring(0, leadParagraph.start()) + replacement
                + intro.substring(leadParagraph.end());
    }

    static LeadParagraph findLeadParagraph(String intro, String entityTypePhrase) {
        Pattern entityTypePattern = historicalEntityTypePattern(entityTypePhrase);
        int searchFrom = 0;
        while (searchFrom < intro.length()) {
            int paragraphEnd = intro.indexOf("\n\n", searchFrom);
            if (paragraphEnd < 0) {
                paragraphEnd = intro.length();
            }
            String paragraph = intro.substring(searchFrom, paragraphEnd);
            if (paragraph.contains("'''") && entityTypePattern.matcher(paragraph).find()) {
                return new LeadParagraph(searchFrom, paragraphEnd, paragraph);
            }
            if (paragraphEnd == intro.length()) {
                return null;
            }
            searchFrom = paragraphEnd + 2;
        }
        return null;
    }

    private static String formatNewHromadas(OldCommuneData commune) {
        List<String> links = commune.hromadas.values().stream()
                .sorted(Comparator.comparing(
                        hromada -> extractHromadaProperName(hromada.name()),
                        ROMANIAN_COLLATOR))
                .map(hromada -> "{{Ill-wd|" + hromada.entity().getId()
                        + "|3=comunității teritoriale "
                        + extractHromadaProperName(hromada.name()) + "}}")
                .distinct()
                .toList();
        if (links.size() == 1) {
            return links.get(0);
        }
        return "comunităților teritoriale " + joinWithAnd(links.stream()
                .map(link -> link.replace("|3=comunității teritoriale ", "|3="))
                .toList());
    }

    static String extractHromadaProperName(String label) {
        String cleaned = label.trim().replaceFirst(
                "(?iu)^(?:hromad[aă]?|comunitatea(?:\\s+teritorială)?|comuna)"
                        + "(?:\\s+(?:teritorială|urbană|rurală|de așezare))*\\s+",
                "");
        // Drop remaining lowercase classifier words, keeping multi-word names such as "Ruska Poleana".
        String[] words = cleaned.split("\\s+");
        for (int index = 0; index < words.length; index++) {
            if (!Character.isLowerCase(words[index].codePointAt(0))) {
                return String.join(" ", java.util.Arrays.copyOfRange(words, index, words.length));
            }
        }
        return cleaned;
    }

    static String formatNewRaions(Iterable<RaionSuccessor> successors) {
        List<String> links = java.util.stream.StreamSupport.stream(successors.spliterator(), false)
                .filter(successor -> !isFormerDistrict(successor.entity()))
                .sorted(Comparator.comparing(RaionSuccessor::name, String.CASE_INSENSITIVE_ORDER))
                .map(successor -> "{{Ill-wd|" + successor.entity().getId()
                        + "|3=" + successor.name() + "}}")
                .distinct()
                .toList();
        if (links.size() == 1) {
            return links.get(0).replace("|3=", "|3=raionul ");
        }
        return "raioanele " + joinWithAnd(links);
    }

    static String normalizeQid(String id) {
        if (id == null || id.isBlank()) {
            return id;
        }
        return id.startsWith("Q") ? id : "Q" + id;
    }

    static String joinWithAnd(List<String> values) {
        if (values.size() < 2) {
            return values.isEmpty() ? "" : values.get(0);
        }
        return String.join(", ", values.subList(0, values.size() - 1))
                + " și " + values.get(values.size() - 1);
    }

    static HistoricalName parseHistoricalName(String firstLine, String entityTypePhrase) {
        int boldEnd = firstLine.indexOf("'''", 3);
        if (boldEnd < 0) {
            return null;
        }
        int bracketStart = firstLine.indexOf('(', boldEnd + 3);
        if (bracketStart < 0) {
            return null;
        }
        int bracketEnd = matchingClosingParenthesis(firstLine, bracketStart);
        if (bracketEnd < 0) {
            return null;
        }
        Matcher typeMatcher = historicalEntityTypePattern(entityTypePhrase)
                .matcher(firstLine);
        if (!typeMatcher.find(bracketEnd + 1)) {
            return null;
        }
        int phraseEnd = typeMatcher.end();
        int sentenceEnd = firstLine.indexOf('.', phraseEnd);
        if (sentenceEnd < 0) {
            sentenceEnd = firstLine.length();
        }
        return new HistoricalName(
                firstLine.substring(0, boldEnd + 3).trim(),
                firstLine.substring(bracketStart + 1, bracketEnd),
                firstLine.substring(phraseEnd, sentenceEnd),
                firstLine.substring(Math.min(sentenceEnd + 1, firstLine.length())));
    }

    private static Pattern historicalEntityTypePattern(String entityTypePhrase) {
        String article = substringBefore(entityTypePhrase, " ").trim();
        String type = entityTypePhrase.substring(article.length()).trim();
        return Pattern.compile("(?i)\\b" + Pattern.quote(article)
                + "\\s+(?:\\[\\[[^\\]|]+\\|)?" + Pattern.quote(type) + "(?:\\]\\])?");
    }

    static String unifiedDiff(String title, String before, String after) {
        List<String> oldLines = lines(before);
        List<String> newLines = lines(after);
        var patch = DiffUtils.diff(oldLines, newLines);
        List<String> diffLines = UnifiedDiffUtils.generateUnifiedDiff(
                title, title, oldLines, patch, 3);
        return diffLines.isEmpty() ? "--- " + title + "\n+++ " + title + "\n(no changes)"
                : String.join("\n", diffLines);
    }

    private static List<String> lines(String text) {
        return List.of(text.replace("\r\n", "\n").split("\n", -1));
    }

    private static int matchingClosingParenthesis(String text, int opening) {
        int depth = 0;
        for (int index = opening; index < text.length(); index++) {
            char current = text.charAt(index);
            if (current == '(') {
                depth++;
            } else if (current == ')' && --depth == 0) {
                return index;
            }
        }
        return -1;
    }

    static String wikilinkTarget(String wikilink) {
        if (wikilink == null || !wikilink.startsWith("[[") || !wikilink.endsWith("]]")) {
            return null;
        }
        return trimToNull(substringBefore(wikilink.substring(2, wikilink.length() - 2), "|"));
    }

    private static final class OldCommuneData {
        private final String title;
        private String oldRaionTitle;
        private final Map<String, Entity> villages = new LinkedHashMap<>();
        private final Map<String, HromadaData> hromadas = new LinkedHashMap<>();
        private final Set<String> raionIds = new LinkedHashSet<>();

        private OldCommuneData(String title) {
            this.title = title;
        }
    }

    private record HromadaData(Entity entity, String name) {}

    private static final class NewHromadaData {
        private final Entity entity;
        private final Entity raion;
        private final String raionName;
        private final String regionName;
        private final Map<String, HromadaSettlement> settlements = new LinkedHashMap<>();

        private NewHromadaData(Entity entity, Entity raion, String raionName, String regionName) {
            this.entity = entity;
            this.raion = raion;
            this.raionName = raionName;
            this.regionName = regionName;
        }
    }

    private record HromadaSettlement(Entity entity, String name) {}

    private static final class NewRaionData {
        private final Entity entity;
        private final String name;
        private final String regionName;
        private final Set<String> oldRaionIds = new LinkedHashSet<>();
        private final Map<String, String> oldRaionsById = new LinkedHashMap<>();

        private NewRaionData(Entity entity, String name, String regionName) {
            this.entity = entity;
            this.name = name;
            this.regionName = regionName;
        }
    }

    private static final class OldRaionData {
        private final String title;
        private final Map<String, RaionSuccessor> successors = new LinkedHashMap<>();
        private final Set<String> historicalEntityIds = new LinkedHashSet<>();

        private OldRaionData(String title) {
            this.title = title;
        }
    }

    record RaionSuccessor(Entity entity, String name) {}

    record HistoricalName(String name, String bracketContent, String remainder,
            String trailingText) {}

    record LeadParagraph(int start, int end, String text) {}

    /**
     * Walks up the P131 chain to find an ancestor Entity whose ro label contains the given keyword.
     */
    private Entity findAncestorEntityByLabel(Entity entity, String keyword, int maxDepth)
            throws IOException, WikibaseException {
        if (maxDepth <= 0) {
            return null;
        }
        Set<Claim> p131Claims = entity.getBestClaims(P131);
        if (p131Claims == null || p131Claims.isEmpty()) {
            return null;
        }

        for (Claim claim : p131Claims) {
            if (!(claim.getValue() instanceof Item itemValue)) {
                continue;
            }
            Entity adminEntity = getWikidataEntity(itemValue.getEnt());
            if (adminEntity == null) {
                continue;
            }
            if (isFormerDistrict(adminEntity)) {
                continue;
            }
            String roLabel = adminEntity.getLabels().get("ro");
            String ukLabel = adminEntity.getLabels().get("uk");
            boolean matchesRaion = "raion".equalsIgnoreCase(keyword)
                    ? hasInstanceOf(adminEntity, RAION_QID)
                            || (roLabel != null && roLabel.toLowerCase().contains("raion"))
                            || (ukLabel != null && ukLabel.toLowerCase().contains("район"))
                    : roLabel != null && roLabel.toLowerCase().contains(keyword);
            if (matchesRaion) {
                return adminEntity;
            }
            // recurse up
            Entity found = findAncestorEntityByLabel(adminEntity, keyword, maxDepth - 1);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    static boolean hasInstanceOf(Entity entity, String qid) {
        Set<Claim> claims = entity.getClaims(P31);
        return claims != null && claims.stream()
                .filter(claim -> claim.getValue() instanceof Item)
                .anyMatch(claim -> normalizeQid(((Item) claim.getValue()).getEnt().getId())
                        .equals(qid));
    }

    /**
     * Finds the hromada this settlement belongs to by walking the P131 chain
     * and checking P31 (instance of) for Q19356062 or the label for "hromad".
     */
    private Entity findHromada(Entity entity) throws IOException, WikibaseException {
        Set<Claim> p131Claims = entity.getBestClaims(P131);
        if (p131Claims == null || p131Claims.isEmpty()) {
            return null;
        }

        for (Claim claim : p131Claims) {
            if (!(claim.getValue() instanceof Item itemValue)) {
                continue;
            }
            Entity adminEntity = getWikidataEntity(itemValue.getEnt());
            if (adminEntity == null) {
                continue;
            }
            if (isHromada(adminEntity)) {
                return adminEntity;
            }
            // Try one level up (settlement -> village council -> hromada)
            Set<Claim> parentClaims = adminEntity.getBestClaims(P131);
            if (parentClaims != null) {
                for (Claim parentClaim : parentClaims) {
                    if (!(parentClaim.getValue() instanceof Item parentItem)) {
                        continue;
                    }
                    Entity parentEntity = getWikidataEntity(parentItem.getEnt());
                    if (parentEntity != null && isHromada(parentEntity)) {
                        return parentEntity;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Fallback: extracts the hromada from the Ukrainian Wikipedia article infobox.
     * Gets the ukwiki page title from the Wikidata sitelinks, fetches the article,
     * parses the "| громада = [[...]]" field, then looks up its Wikidata entity.
     */
    /**
     * The page is known to exist through its sitelink, so a missing text means the API
     * throttled us ("You are making too many requests"); wait and retry a few times.
     */
    private String fetchSitelinkedUkWikiText(String ukTitle) throws IOException {
        for (int attempt = 0; attempt < 4; attempt++) {
            if (attempt > 0) {
                System.err.println("  ukwiki returned no text for '" + ukTitle
                        + "', retrying in " + (30 * attempt) + " s");
                try {
                    Thread.sleep(30_000L * attempt);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            List<String> ukTexts = ukWiki.getPageText(Collections.singletonList(ukTitle));
            if (ukTexts != null && !ukTexts.isEmpty() && ukTexts.get(0) != null) {
                return ukTexts.get(0);
            }
        }
        return null;
    }

    Entity findHromadaFromUkWiki(Entity wdEntity) throws IOException {
        Sitelink ukSitelink = wdEntity.getSitelinks().get("ukwiki");
        if (ukSitelink == null) {
            return null;
        }
        String ukTitle = ukSitelink.getPageName();
        String ukText = fetchSitelinkedUkWikiText(ukTitle);
        if (ukText == null) {
            return null;
        }
        String linkedHromadaUkTitle = extractUkrainianInfoboxHromada(ukText);
        if (linkedHromadaUkTitle == null) {
            return null;
        }
        List<String> resolvedTitles = ukWiki.resolveRedirects(
                Collections.singletonList(linkedHromadaUkTitle));
        String hromadaUkTitle = resolvedTitles != null && !resolvedTitles.isEmpty()
                && resolvedTitles.get(0) != null
                ? resolvedTitles.get(0)
                : linkedHromadaUkTitle;
        try {
            Entity hromadaEntity = getWikidataEntityByArticle("ukwiki", hromadaUkTitle);
            if (hromadaEntity != null) {
                return hromadaEntity;
            }
        } catch (WikibaseException e) {
            System.err.println("  Could not look up hromada from ukwiki title '"
                    + linkedHromadaUkTitle + "' (resolved as '"
                    + hromadaUkTitle + "'): " + e.getMessage());
        }
        return null;
    }

    static String extractUkrainianInfoboxHromada(String text) {
        int articleLeadStart = articleLeadStart(text);
        String infoboxPrefix = articleLeadStart >= 0
                ? text.substring(0, articleLeadStart)
                : text;
        int templateStart = infoboxPrefix.indexOf("{{");
        while (templateStart >= 0) {
            ParseResult<WikiTemplate> parsed = new WikiTemplateParser()
                    .parse(infoboxPrefix.substring(templateStart));
            WikiTemplate template = parsed != null ? parsed.getIdentifiedPart() : null;
            if (template != null) {
                List<org.wikipedia.ro.model.WikiPart> hromadaParts =
                        template.getParam("громада");
                if (hromadaParts != null && !hromadaParts.isEmpty()) {
                    String value = hromadaParts.stream()
                            .map(Object::toString)
                            .collect(java.util.stream.Collectors.joining());
                    Matcher linkMatcher = Pattern.compile("\\[\\[([^|\\]]+)(?:\\||\\]\\])")
                            .matcher(value);
                    if (linkMatcher.find()) {
                        return linkMatcher.group(1).trim();
                    }
                }
            }
            templateStart += 2;
            templateStart = infoboxPrefix.indexOf("{{", templateStart);
        }
        Matcher matcher = UK_INFOBOX_HROMADA_PATTERN.matcher(infoboxPrefix);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    private static int articleLeadStart(String text) {
        Matcher matcher = Pattern.compile("(?m)^.*?'''[^']+'''\\s*&nbsp;\\s*—")
                .matcher(text);
        return matcher.find() ? matcher.start() : -1;
    }

    private boolean isHromada(Entity entity) {
        Set<Claim> p31Claims = entity.getBestClaims(P31);
        if (p31Claims != null) {
            for (Claim claim : p31Claims) {
                if (claim.getValue() instanceof Item item
                        && HROMADA_QID.equals(normalizeQid(item.getEnt().getId()))) {
                    return true;
                }
            }
        }
        String roLabel = entity.getLabels().get("ro");
        if (roLabel != null && roLabel.toLowerCase().contains("hromad")) {
            return true;
        }
        String ukLabel = entity.getLabels().get("uk");
        return ukLabel != null && ukLabel.toLowerCase().contains("громад");
    }

    @FunctionalInterface
    private interface WikidataOperation<T> {
        T execute() throws IOException, WikibaseException;
    }

    private <T> T readWikidata(WikidataOperation<T> operation) throws IOException, WikibaseException {
        try {
            return operation.execute();
        } catch (IOException | WikibaseException e) {
            if (!isAuthenticationRequired(e)) {
                throw e;
            }
        } catch (AssertionError e) {
            if (!isAuthenticationRequired(e)) {
                throw e;
            }
        }

        loginToWikidata();
        return operation.execute();
    }

    private Entity getWikidataEntity(Entity reference) throws IOException, WikibaseException {
        return getWikidataEntity(reference.getId());
    }

    private Entity getWikidataEntity(String id) throws IOException, WikibaseException {
        ensureWikidataCache();
        return readWikidata(() -> wikidataCache.get(normalizeQid(id)));
    }

    private Entity getWikidataEntityByArticle(String site, String title)
            throws IOException, WikibaseException {
        ensureWikidataCache();
        return readWikidata(() -> wikidataCache.getByArticle(site, title));
    }

    private void ensureWikidataCache() {
        if (wikidataCache == null) {
            wikidataCache = new WikidataEntitiesCache(dwiki);
        }
    }

    /** All Wikidata reads and writes go through the cache, which keeps itself up to date. */
    private WikidataEntitiesCache wikidataCache() {
        ensureWikidataCache();
        return wikidataCache;
    }

    private static boolean isAuthenticationRequired(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && WIKIDATA_AUTH_FAILURE_PATTERN.matcher(message).find()) {
                return true;
            }
        }
        return false;
    }

    private void loginToWikidata() throws IOException, WikibaseException {
        if (dwikiCreds == null) {
            dwikiCreds = identifyCredentials("dwiki");
        }
        int assertionMode = dwiki.getAssertionMode();
        dwiki.setAssertionMode(Wiki.ASSERT_NONE);
        try {
            try {
                dwiki.loginWithCredentials(dwikiCreds.username, dwikiCreds.password);
            } catch (FailedLoginException e) {
                throw new WikibaseException("Could not authenticate to Wikidata", e);
            }
            wikidataLoggedIn = true;
        } finally {
            dwiki.setAssertionMode(assertionMode);
        }
    }

    private void logMemoryUsage(String label) {
        MemoryUsage heap = memoryBean.getHeapMemoryUsage();
        long usedMB = heap.getUsed() / (1024 * 1024);
        long maxMB = heap.getMax() / (1024 * 1024);
        System.out.printf("[Memory] %s: %d MB used / %d MB max (%.0f%%)%n",
                label, usedMB, maxMB, (100.0 * heap.getUsed() / heap.getMax()));
        if (usedMB > maxMB * 0.85) {
            System.err.println("[Memory] WARNING: heap usage above 85%");
        }
    }
}
