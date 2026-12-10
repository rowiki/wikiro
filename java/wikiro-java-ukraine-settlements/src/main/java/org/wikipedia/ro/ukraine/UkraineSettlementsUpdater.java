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
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    private static final String REGION_CATEGORY_PREFIX = "Categorie:Regiunea ";
    private static final String[] SETTLEMENT_CATEGORY_PATTERNS = {
        "Categorie:Sate din regiunea %s",
        "Categorie:Așezări de tip urban din regiunea %s",
        "Categorie:Orașe raionale din regiunea %s",
        "Categorie:Orașe regionale din regiunea %s"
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

    /** Q114072597 = "former district of Ukraine" */
    private static final String FORMER_DISTRICT_QID = "Q114072597";

    /** Regions where the settlement's existing Romanian name/title predates the 2020 reform
     *  and must be kept as-is, instead of being replaced/renamed using the new raion/hromada. */
    private static final Set<String> SPECIAL_RO_NAME_REGIONS =
            Set.of("Transcarpatia", "Odesa", "Cernăuți");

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
    private static final int API_MAX_LAG_SECONDS = 25;
    private static final String ROMANIAN_COLLATION_RULES =
            "<  0 < 1 < 2 < 3 < 4 < 5 < 6 < 7 < 8 < 9 "
            + "< a, A < ă, Ă < â, Â‚ < b, B < c, C < d, D < e, E < f, F < g, G < h, H < i, I"
            + "< î, Î < j, J < k, K < l, L < m, M < n, N < o, O < p, P < q, Q < r, R"
            + "< s, S < ș, Ș < t, T < ț, Ț < u, U < v, V < w, W < x, X < y, Y < z, Z";
    private static final RuleBasedCollator ROMANIAN_COLLATOR = createRomanianCollator();

    IcuTransliterationService transliterationService;
    private Wiki ukWiki;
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
    private final Set<String> loggedRaionMismatches = new LinkedHashSet<>();
    private final Set<String> loggedRaionInteriorCircumflex = new LinkedHashSet<>();
    private Map<String, OldCommuneData> oldCommunes = new LinkedHashMap<>();
    private Map<String, OldRaionData> oldRaions = new LinkedHashMap<>();
    private Map<String, NewHromadaData> newHromadas = new LinkedHashMap<>();
    private Map<String, NewRaionData> newRaions = new LinkedHashMap<>();
    private boolean wikidataLoggedIn;
    private final MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();

    @Override
    protected void init() throws IOException, FailedLoginException {
        wiki = Wiki.newSession("ro.wikipedia.org");
        dwiki = new Wikibase();
        wikidataCache = new WikidataEntitiesCache(dwiki);
        if (shouldApplyChanges()) {
            wikiCreds = identifyCredentials("rowiki");
            wiki.login(wikiCreds.username, wikiCreds.password);
        }
        wikipediaSetup();
    }

    private void wikipediaSetup() {
        wiki.setMarkBot(true);
        dwiki.setMarkBot(true);
        wiki.setMaxLag(API_MAX_LAG_SECONDS);
        dwiki.setMaxLag(API_MAX_LAG_SECONDS);
        wiki.setAssertionMode(shouldApplyChanges() ? Wiki.ASSERT_USER : Wiki.ASSERT_NONE);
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
        System.out.println(shouldApplyChanges()
                ? "Mode: APPLY CHANGES"
                : "Mode: LOG ONLY (use -D" + APPLY_CHANGES_PROPERTY + "=true to apply edits)");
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
                            processSettlement(settlement, regionName, settlementType);
                        } catch (IOException e) {
                            System.err.println("Could not process settlement " + settlement + ": " + e);
                        }
                        processedCount++;
                        if (processedCount % MEMORY_LOG_INTERVAL == 0) {
                            logMemoryUsage("After " + processedCount + " settlements");
                        }
                    }
                }
                processOldCommunes(regionName);
                processOldRaions(regionName);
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
        } else if (pattern.startsWith("Categorie:Așezări de tip urban")) {
            return "o așezare de tip urban";
        } else {
            return "un oraș";
        }
    }

    private void processSettlement(String pageName, String regionName, String settlementType)
            throws IOException {
        Entity wdEntity = null;
        Entity hromadaEntity = null;
        Entity raionEntity = null;

        try {
            wdEntity = getWikidataEntityByArticle("rowiki", pageName);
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

        // Transcarpatia/Odesa/Cernăuți keep their pre-existing Romanian name/title;
        // elsewhere the settlement is (re)named after a transliteration of its Ukrainian name.
        boolean useExistingRoName = SPECIAL_RO_NAME_REGIONS.contains(regionName);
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
        String hromadaName = computeHromadaLabel(hromadaEntity, regionName);

        // New raion QID and name
        String raionQid = raionEntity != null ? raionEntity.getId() : null;
        String raionName = computeRaionName(raionEntity, regionName);
        String proposedSettlementTitle = null;

        // --- Renamings report ---
        if (!useExistingRoName) {
            boolean plainNamePreferred = "un oraș".equals(settlementType) || isUrbanTypeSettlement(wdEntity);
            String proposedTitle = proposeTitle(pageName, settlementName, raionName,
                    hromadaEntity, regionName, plainNamePreferred);
            if (proposedTitle != null && !proposedTitle.equals(pageName)) {
                StringBuilder renamingLine = new StringBuilder();
                renamingLine.append(pageName).append(" --> ").append(proposedTitle);
                // Check if the final proposed title already exists
                boolean[] finalExists = wiki.exists(Collections.singletonList(proposedTitle));
                if (finalExists[0] && !redirectsTo(proposedTitle, pageName)) {
                    renamingLine.append(" EXISTS");
                } else {
                    proposedSettlementTitle = proposedTitle;
                }
                renamingsReport.println(renamingLine);
            }
        }

        // --- Admin links report ---
        if (wdEntity != null) {
            String raionLink = buildAdminLink(raionEntity, "Raionul", raionName);
            String hromadaLink = buildAdminLink(hromadaEntity, null, hromadaName);
            adminLinksReport.println(wdEntity.getId() + ": " + pageName
                    + " -- raion " + raionLink + " -- hromada " + hromadaLink);
        }

        // Get article text and extract old admin info from the intro
        List<String> texts = wiki.getPageText(Collections.singletonList(pageName));
        String pageText = defaultString(texts != null && !texts.isEmpty() ? texts.get(0) : null);
        String intro = extractIntro(pageText);

        String oldCommuneLink = extractMatch(OLD_COMMUNE_LINK_PATTERN, intro);
        String oldRaionLink = extractMatch(OLD_RAION_LINK_PATTERN, intro);
        boolean wasOldResidence = RESIDENCE_PATTERN.matcher(intro).find();
        registerOldCommune(oldCommuneLink, wdEntity, hromadaEntity, hromadaName, pageName);
        try {
            registerOldRaion(oldRaionLink, wdEntity, raionEntity, raionName);
            registerNewRaion(raionEntity, raionName, regionName, wdEntity);
        } catch (WikibaseException e) {
            System.err.printf("Could not resolve historical raion for %s: %s%n", pageName, e.getMessage());
        }
        registerNewHromada(hromadaEntity, raionEntity, raionName, wdEntity,
                settlementName, regionName);

        // Compose the new intro
        String newIntro = composeNewIntro(
                settlementName, settlementType, hromadaQid, hromadaName,
                raionQid, raionName, regionName, oldCommuneLink, oldRaionLink, wasOldResidence,
                oldNames);

        String newArticleText = replaceInitialAdministrativePhrase(pageText, newIntro);

        System.out.println("=== " + pageName + " ===");
        System.out.println(newArticleText);
        System.out.println();

        textChangesReport.println("-------- " + pageName + " -------");
        textChangesReport.println(unifiedDiff(pageName, pageText, newArticleText));
        textChangesReport.println();

        if (!newArticleText.equals(pageText)) {
            applyArticleChange(pageName, newArticleText,
                    "Actualizare introducere și structură administrativă");
        }
        if (proposedSettlementTitle != null) {
            applyArticleMove(pageName, proposedSettlementTitle,
                    "Actualizare denumire");
        }
    }

    /**
     * Picks the first free title among, in order: the plain name (only for cities and
     * urban-type settlements), "name, raion", and "name (hromada capital), raion".
     * A title is free if it does not exist or merely redirects to the current page.
     * If none is free, the last candidate is returned (the caller flags it as EXISTS).
     * Returns null if there is no candidate.
     */
    private String proposeTitle(String pageName, String settlementName, String raionName,
            Entity hromadaEntity, String regionName, boolean plainNamePreferred) throws IOException {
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
        String hromadaCapitalName = findHromadaCapitalName(hromadaEntity, regionName);
        if (hromadaCapitalName != null) {
            last = settlementName + " (" + hromadaCapitalName + "), " + raionName;
        }
        return last;
    }

    private boolean isFreeTitle(String title, String pageName) throws IOException {
        return title.equals(pageName)
                || !wiki.exists(Collections.singletonList(title))[0]
                || redirectsTo(title, pageName);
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
            sb.append("{{Ill-wd|").append(hromadaQid).append("|").append(hromadaName).append("}}");
        } else {
            sb.append("<!-- comunitate teritorială necunoscută -->");
        }
        sb.append(", ");

        // New raion
        if (raionQid != null && raionName != null) {
            sb.append("{{Ill-wd|").append(raionQid).append("|raionul ").append(raionName).append("}}");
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

    static String normalizeExistingArticleLead(String existingText, String generatedText) {
        String generatedLead = generatedLeadBlock(generatedText);
        if (generatedLead == null) {
            return existingText;
        }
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
     * Resolves the settlement's display name/title. In {@link #SPECIAL_RO_NAME_REGIONS},
     * the existing Romanian Wikidata label (i.e. the pre-2020-reform name) is kept;
     * elsewhere the Ukrainian label is transliterated instead, per the new naming convention.
     */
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
        return "{{langx|uk|" + oldName + "}}, transliterat {{Transliterează|"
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
     * Resolves a raion name from P138 or its capital outside the three special regions.
     * Special regions keep their existing Romanian name and are checked for internal î.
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
        if (SPECIAL_RO_NAME_REGIONS.contains(regionName)) {
            String romanianName = extractCleanRomanianName(raionEntity, "raion");
            logRaionWithInteriorCircumflex(raionEntity, regionName, romanianName);
            return existingName;
        }

        String calculatedName = findRaionNamingName(raionEntity, regionName);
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

    private String findRaionNamingName(Entity raionEntity, String regionName) {
        Set<Claim> namedAfterClaims = raionEntity.getBestClaims(P138);
        if (namedAfterClaims != null) {
            for (Claim claim : namedAfterClaims) {
                if (!(claim.getValue() instanceof Item namedAfterItem)) {
                    continue;
                }
                try {
                    Entity namingEntity = getWikidataEntity(namedAfterItem.getEnt());
                    String name = resolveEntityDisplayName(namingEntity, regionName);
                    if (name != null) {
                        return name;
                    }
                } catch (Exception e) {
                    System.err.println("  Could not fetch P138 (named after) value for raion "
                            + raionEntity.getId() + ": " + e.getMessage());
                }
            }
        }
        return findHromadaCapitalName(raionEntity, regionName);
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
     * or a P138 "named after" value): in {@link #SPECIAL_RO_NAME_REGIONS} its Romanian
     * label is preferred, elsewhere its Ukrainian label is transliterated instead (its
     * Romanian label, if any, is ignored outside those regions).
     */
    private String resolveEntityDisplayName(Entity entity, String regionName) {
        if (entity == null) {
            return null;
        }
        if (SPECIAL_RO_NAME_REGIONS.contains(regionName)) {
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
    private String computeHromadaLabel(Entity hromadaEntity, String regionName) {
        if (hromadaEntity == null) {
            return null;
        }

        // Determine hromada type from Ukrainian label
        String hromadaType = determineHromadaType(hromadaEntity);

        // Find the naming source: P138 ("named after") first, then the capital (P36)
        String namingName = findHromadaNamingName(hromadaEntity, regionName);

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
    private String findHromadaNamingName(Entity hromadaEntity, String regionName) {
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
                    String resolved = resolveEntityDisplayName(namedAfterEntity, regionName);
                    if (resolved != null) {
                        return resolved;
                    }
                } catch (Exception e) {
                    System.err.println("  Could not fetch P138 (named after) value for hromada "
                            + hromadaEntity.getId() + ": " + e.getMessage());
                }
            }
        }
        return findHromadaCapitalName(hromadaEntity, regionName);
    }

    /**
     * Finds the hromada capital's name by looking up the P36 (capital) claim.
     * Returns the Romanian label of the capital in {@link #SPECIAL_RO_NAME_REGIONS},
     * or a transliterated Ukrainian label otherwise.
     */
    private String findHromadaCapitalName(Entity hromadaEntity, String regionName) {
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
                String resolved = resolveEntityDisplayName(capitalEntity, regionName);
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

    private void registerOldCommune(String communeLink, Entity villageEntity, Entity hromadaEntity,
            String hromadaName, String villagePageName) {
        String communeTitle = wikilinkTarget(communeLink);
        if (communeTitle == null || villageEntity == null) {
            return;
        }
        OldCommuneData commune = oldCommunes.computeIfAbsent(communeTitle, OldCommuneData::new);
        commune.villages.put(villagePageName, villageEntity);
        if (hromadaEntity != null && hromadaName != null) {
            commune.hromadas.put(hromadaEntity.getId(), new HromadaData(hromadaEntity, hromadaName));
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
        List<String> texts = wiki.getPageText(Collections.singletonList(commune.title));
        String pageText = defaultString(texts != null && !texts.isEmpty() ? texts.get(0) : null);
        if (pageText.isEmpty()) {
            oldCommunesReport.println("SKIPPED " + commune.title + ": article has no text");
            return;
        }

        Entity communeEntity = getWikidataEntityByArticle("rowiki", commune.title);
        Long disestablishedYear = findCommuneDisestablishedYear(communeEntity, commune);
        if (communeEntity == null || disestablishedYear == null || commune.hromadas.isEmpty()) {
            String message = "SKIPPED " + commune.title + ": incomplete data in " + regionName
                    + " (item=" + (communeEntity != null)
                    + ", year=" + (disestablishedYear != null)
                    + ", hromadas=" + commune.hromadas.size() + ")";
            System.err.println(message);
            oldCommunesReport.println(message);
            return;
        }

        String newIntro = rewriteOldCommuneIntro(pageText, disestablishedYear, commune);
        if (newIntro == null) {
            oldCommunesReport.println("SKIPPED " + commune.title + ": intro format not recognized");
            return;
        }
        if (newIntro.equals(extractIntro(pageText))) {
            oldCommunesReport.println("UNCHANGED " + commune.title);
            return;
        }
        String rest = extractRest(pageText);
        String newArticleText = newIntro + (rest.isEmpty() ? "" : "\n" + rest);
        applyArticleChange(
                commune.title,
                newArticleText,
                "Actualizare comună desființată și repartizarea localităților");

        System.out.println("=== " + commune.title + " (old commune) ===");
        System.out.println(newArticleText);
        System.out.println();

        textChangesReport.println("-------- " + commune.title + " [old commune] -------");
        textChangesReport.println(unifiedDiff(commune.title, pageText, newArticleText));
        textChangesReport.println();
        oldCommunesReport.println("-------- " + commune.title + " -------");
        oldCommunesReport.println(unifiedDiff(commune.title, pageText, newArticleText));
        oldCommunesReport.println();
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
        String articleText = buildNewRaionArticle(raion);
        Sitelink existingSitelink = raion.entity.getSitelinks().get("rowiki");
        if (existingSitelink != null) {
            normalizeExistingNewRaion(existingSitelink.getPageName(), articleText, raion);
            return;
        }
        String categoryTitle = "Categorie:Raioane din regiunea " + raion.regionName;
        boolean categoryExists = wiki.exists(Collections.singletonList(categoryTitle))[0];
        String categoryText = "[[Categorie:Raioane din Ucraina după regiune|"
                + raion.regionName + "]]\n"
                + "[[Categorie:Regiunea " + raion.regionName + "]]";
        boolean titleExists = wiki.exists(Collections.singletonList(title))[0];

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
        } else {
            newRaionsReport.println("PROPOSED " + title);
        }
    }

    private void normalizeExistingNewRaion(String title, String generatedArticleText,
            NewRaionData raion) throws IOException {
        List<String> texts = wiki.getPageText(Collections.singletonList(title));
        String pageText = defaultString(texts != null && !texts.isEmpty() ? texts.get(0) : null);
        if (pageText.isEmpty()) {
            newRaionsReport.println("SKIPPED " + title + ": article has no text");
            return;
        }
        String normalized = normalizeExistingArticleLead(pageText, generatedArticleText);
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
                ? resolveEntityDisplayName(capital, raion.regionName)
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
                String name = resolveHistoricalRaionName(entity, raion.regionName);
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

    String resolveHistoricalRaionName(Entity entity, String regionName) {
        if (entity == null) {
            return null;
        }
        String romanian = extractCleanRomanianName(entity, "raion");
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
            String hromadaName = resolveNewHromadaName(hromada.entity);
            if (hromadaName == null) {
                hromadasReport.println("SKIPPED " + hromada.entity.getId()
                        + ": hromada name unavailable; " + hromadaNameSources(hromada.entity));
                return;
            }
            String articleTitle = "Comunitatea teritorială " + hromadaName + ", " + hromada.raionName;
            collectHromadaSettlements(hromada);
            String articleText = buildNewHromadaArticle(hromada, hromadaName);
            if (wiki.exists(Collections.singletonList(articleTitle))[0]) {
                normalizeExistingNewHromada(articleTitle, articleText, hromada);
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

        String resolveNewHromadaName(Entity hromadaEntity)
                throws IOException, WikibaseException {
            String romanianLabel = hromadaEntity.getLabels().get("ro");
            if (romanianLabel != null && !looksLikeRaionLabel(romanianLabel)) {
                return extractHromadaProperName(romanianLabel);
            }
            Entity namingEntity = firstClaimedEntity(hromadaEntity, P138);
            if (namingEntity == null) {
                namingEntity = firstClaimedEntity(hromadaEntity, P36);
            }
            return namingEntity != null ? preferredUkrainianNameTransliterated(namingEntity) : null;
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
                    String name = resolveEntityDisplayName(settlement, hromada.regionName);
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
                        ? links.size() + " " + (type == SettlementType.VILLAGE ? "sate" : "cătune")
                        : joinWithAnd(links);
                summaryParts.add(formatSettlementGroupSummary(
                        type, label, enumeration, summarized));
                if (summarized) {
                    detailParagraphs.add(capitalize(type.plural()) + " comunității teritoriale sunt:\n"
                            + "{{Coloane-start|num=2}}\n* "
                            + String.join("\n* ", links)
                            + "\n{{Coloane-sfârsit}}");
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
            if (types.contains(VILLAGE_QID)) {
                return SettlementType.VILLAGE;
            }
            return types.contains(HUMAN_SETTLEMENT_QID)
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
            HAMLET("cătunul", "cătunele"),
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

        String newIntro = rewriteOldRaionIntro(pageText, disestablishedYear, oldRaion);
        if (newIntro == null) {
            oldRaionsReport.println("SKIPPED " + articleTitle + ": intro format not recognized");
            return;
        }
        if (newIntro.equals(extractIntro(pageText))) {
            oldRaionsReport.println("UNCHANGED " + articleTitle);
            return;
        }
        String rest = extractRest(pageText);
        String newArticleText = newIntro + (rest.isEmpty() ? "" : "\n" + rest);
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
            wiki.move(source, destination, summary);
        } catch (LoginException e) {
            throw new IOException("Could not move " + source + " to " + destination, e);
        }
    }

    private static boolean shouldApplyChanges() {
        return Boolean.parseBoolean(System.getProperty(APPLY_CHANGES_PROPERTY, "false"));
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
            return candidates.get(index);
        }
        return null;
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
        String[] words = cleaned.split("\\s+");
        for (int index = 1; index < words.length; index++) {
            String word = words[index];
            int codePoint = word.codePointAt(0);
            if (Character.isUpperCase(codePoint)) {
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
        private final Map<String, Entity> villages = new LinkedHashMap<>();
        private final Map<String, HromadaData> hromadas = new LinkedHashMap<>();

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
    Entity findHromadaFromUkWiki(Entity wdEntity) throws IOException {
        Sitelink ukSitelink = wdEntity.getSitelinks().get("ukwiki");
        if (ukSitelink == null) {
            return null;
        }
        String ukTitle = ukSitelink.getPageName();
        List<String> ukTexts = ukWiki.getPageText(Collections.singletonList(ukTitle));
        if (ukTexts == null || ukTexts.isEmpty() || ukTexts.get(0) == null) {
            return null;
        }
        String ukText = ukTexts.get(0);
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
