package org.wikipedia.ro.villagesfixer;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static java.util.stream.Collectors.joining;
import static org.apache.commons.lang3.StringUtils.defaultIfBlank;
import static org.apache.commons.lang3.StringUtils.defaultIfEmpty;
import static org.apache.commons.lang3.StringUtils.defaultString;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isEmpty;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.apache.commons.lang3.StringUtils.isNotEmpty;
import static org.apache.commons.lang3.StringUtils.join;
import static org.apache.commons.lang3.StringUtils.lowerCase;
import static org.apache.commons.lang3.StringUtils.replaceEach;
import static org.apache.commons.lang3.StringUtils.substring;
import static org.apache.commons.lang3.StringUtils.substringAfter;
import static org.apache.commons.lang3.StringUtils.substringBefore;
import static org.apache.commons.lang3.StringUtils.trim;
import static org.apache.commons.lang3.Strings.CI;
import static org.apache.commons.lang3.Strings.CS;
import static org.wikibase.WikibasePropertyFactory.getWikibaseProperty;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.text.ParseException;
import java.text.RuleBasedCollator;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.security.auth.login.LoginException;

import org.apache.commons.collections4.SetUtils;
import org.apache.commons.collections4.keyvalue.DefaultMapEntry;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.slf4j.LoggerFactory;
import org.slf4j.bridge.SLF4JBridgeHandler;
import org.wikibase.Wikibase;
import org.wikibase.WikibaseException;
import org.wikibase.data.Claim;
import org.wikibase.data.CommonsMedia;
import org.wikibase.data.Entity;
import org.wikibase.data.Item;
import org.wikibase.data.LanguageString;
import org.wikibase.data.Property;
import org.wikibase.data.Quantity;
import org.wikibase.data.Rank;
import org.wikibase.data.Snak;
import org.wikibase.data.StringData;
import org.wikibase.data.Time;
import org.wikibase.data.URLData;
import org.wikibase.data.WikibaseData;
import org.wikipedia.Wiki;
import org.wikipedia.ro.InitializableComparator;
import org.wikipedia.ro.cache.WikidataEntitiesCache;
import org.wikipedia.ro.model.PlainText;
import org.wikipedia.ro.model.WikiLink;
import org.wikipedia.ro.model.WikiPart;
import org.wikipedia.ro.model.WikiTemplate;
import org.wikipedia.ro.parser.AggregatingParser;
import org.wikipedia.ro.parser.ParseResult;
import org.wikipedia.ro.parser.WikiTemplateParser;
import org.wikipedia.ro.parser.WikiTextParser;
import org.wikipedia.ro.utils.LinkUtils;
import org.wikipedia.ro.utils.RetryHelper;
import org.wikipedia.ro.utils.WikipediaPageCache;
import org.wikipedia.ro.villagesfixer.model.DMSCoordinates;
import org.wikipedia.ro.villagesfixer.model.DMSValue;

import com.mongodb.BasicDBObject;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.jul.LevelChangePropagator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.ConsoleAppender;

public class FixVillages {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(FixVillages.class);
    private static final String CRISANA_LINK = "[[Crișana]]";
    private static final String BANAT_LINK = "[[Banat]]";
    private static final String TRANSYLVANIA_LINK = "[[Transilvania]]";
    private static final String MUNTENIA_LINK = "[[Muntenia]]";
    private static final String MOLDOVA_LINK = "[[Moldova Occidentală|Moldova]]";
    private static final String BUCOVINA_LINK = "[[Bucovina]]";

    private static final NumberFormat RO_NUMBER_FORMAT = NumberFormat.getInstance(Locale.of("ro"));

    private static String collationDescription = "<  0 < 1 < 2 < 3 < 4 < 5 < 6 < 7 < 8 < 9 "
        + "< a, A < ă, Ă < â, Â‚ < b, B < c, C < d, D < e, E < f, F < g, G < h, H < i, I"
        + "< î, Î < j, J < k, K < l, L < m, M < n, N < o, O < p, P < q, Q < r, R"
        + "< s, S < ș, Ș < t, T < ț, Ț < u, U < v, V < w, W < x, X < y, Y < z, Z";
    private static RuleBasedCollator collator = null;
    private static Exception exception;

    // Pattern sentencePattern = Pattern.compile("((.*(\\(.*?\\)))*.*?)(\\.|$)\\s*");
    // Pattern sentencePattern = Pattern.compile(
    // "(([^\\.]*(\\(.*?\\)))*.*?)(((\\.|$)\\s*((\\<ref[^\\/]*?\\>.*?\\<\\/ref\\>)|(\\<ref[^>]*\\/\\>))*)|((\\<ref[^\\/]*?\\>.*?\\<\\/ref\\>)|(\\<ref[^>]*\\/\\>))*\\s*(\\.|$))\\s*");
    private static Pattern manuallyFormatedNumberPattern =
        Pattern.compile("(?<!(?:ormatnum[\\:\\|]\\d{0,9}))\\d+(?:\\.\\s*\\d+)+");
    private static Pattern sentencePattern = Pattern.compile(
        "((?:'''.*?''')?(?:(?:\\[\\[.*?\\]\\])|(\\(.*?\\))|(?:\\<ref[^\\>]*(?:(?:\\/\\>)|(?:\\>.*?\\<\\/ref\\>)))|[^\\[\\]\\.])*+(?:(?:\\<ref[^\\>]*+\\>(?:.*?\\</ref\\>)?)|(?:\\[\\[.*?\\]\\])|[^\\[\\]\\.])*?)(((\\.|$)\\s*((\\<ref[^\\/]*?\\>.*?\\<\\/ref\\>)|(\\<ref[^>]*\\/\\>))*)|((\\<ref[^\\/]*?\\>.*?\\<\\/ref\\>)|(\\<ref[^>]*\\/\\>))*+\\s*(\\.|$))\\s*");
    private static Pattern fullLocationPattern =
        Pattern.compile("\\s*(?:î|di)n \\[\\[județul\\s+.*?(\\|.*?)?\\]\\], \\[\\[.*?\\]\\], \\[\\[România\\]\\]\\,?");
    private static Pattern qualifierPattern = Pattern.compile("'''.*?'''(.*?)\\s+este");
    private static Pattern commentedEol = Pattern.compile("<!\\-\\-[\\r\\n]+\\-\\->");
    private static Pattern imageInInfoboxPattern =
        Pattern.compile("(\\[\\[)?(((Fișier)|(File)|(Imagine)|(Image))\\:)?([^\\|\\]]*)((\\|.*?)*\\]\\])?");
    private static Pattern roFormattedNumberStringRegex = Pattern.compile("\\d+(?:\\.\\d+)*,\\d+");
    private static Pattern simpleRefPattern = Pattern.compile("\\<ref[^\\/\\>]*\\>([^\\<]+)\\</ref\\>");
    private static Pattern numberRangePattern = Pattern.compile("(\\d+)((?:[–\\-]|(?:&ndash;))(\\d+))?");
    private static Pattern ifPattern = Pattern.compile("\\{\\{\\s*#if");
    private static final Pattern HTML_MARKUP_PATTERN =
        Pattern.compile("<!--.*?-->|<\\s*/?\\s*[a-z][^>]*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static Pattern DEMOGRAPHY_TEXT_PATTERN = Pattern.compile(
        "<div style=\"float:(?:left|right)\">\\s*\\{\\{Pie chart(.*?)</div>\\s*Conform (.*?)<ref name=\"insse_20\\d1_rel\">.*?</ref>",
        Pattern.DOTALL);
    private static final String DEMOGRAPHY_START_MARKER = "<!-- secțiune demografie -->";
    private static final String DEMOGRAPHY_END_MARKER = "<!--sfârșit secțiune demografie-->";
    private static Pattern DEMOGRAPHY_MARKED_PATTERN = Pattern.compile(
        "<!--\\s*secțiune demografie\\s*-->.*?<!--\\s*sfârșit secțiune demografie\\s*-->", Pattern.DOTALL);
    private static Pattern REF_PATTERN = Pattern.compile("(<ref[^>]*>)(.*?)</ref>");
    private static final String INTRO_TEMPLATE = "{{Introducere așezare}}";
    private static final Pattern INTRO_TEMPLATE_PATTERN =
        Pattern.compile("\\{\\{\\s*[Ii]ntroducere așezare\\s*(?:\\|[^{}]*)?\\}\\}");
    private static final String INTRO_REF =
        "<ref name=\"lege_290_2018\">{{Cite act|url=https://legislatie.just.ro/Public/DetaliiDocument/208652|year=2018|type=Legea|number=290|legislature=Parlamentul României|chapter=Anexă: Denumirea și componența unităților administrativ-teritoriale pe județe}}</ref>";

    // Official administrative-territorial units dataset from data.gov.ro; used as the source of the UAT areas when the
    // infobox area is not already taken from it.
    private static final Path DBF_FILE = Path.of("/work/var/wki/Unitate_administrativa_UAT.dbf");
    private static final String DBF_CODE_COLUMN = "natCode";
    private static final String DBF_AREA_COLUMN = "Shape_Area";
    private static final BigDecimal SQUARE_METERS_PER_SQUARE_KM = BigDecimal.valueOf(1_000_000);
    private static final String AREA_SOURCE_ITEM = "Q97098010";
    private static final String AREA_SOURCE_URL =
        "https://data.gov.ro/dataset/unitati-administrativ-teritoriale-07-03-2024/resource/7169c5ce-6a88-4fdf-8b78-03069bc09510";
    private static final Pattern PLAIN_DECIMAL_PATTERN = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern RO_DECIMAL_PATTERN = Pattern.compile("\\d{1,3}(?:\\.\\d{3})*(?:,\\d+)?|\\d+(?:,\\d+)?");
    // P2241 (reason for deprecated rank) = Q126598282
    // Wikidata properties used by Modul:Wikidata.findImageAndCaption for the infobox image, in order of precedence
    private static final List<String> INFOBOX_IMAGE_PROPERTIES = List.of("P2716", "P18", "P10", "P1766");
    private static final String DEPRECATION_REASON_PROPERTY = "P2241";
    private static final String DEPRECATION_REASON_ITEM = "Q126598282";

    // DBF records indexed by SIRUTA code (leading zeros stripped), loaded lazily on first need
    private static Map<String, Map<String, String>> dbfByCode = null;

    private enum AreaUpdate {
        NO_DATA, UNCHANGED, UPDATED
    }

    private static String crtSettlementName = null, crtCommuneName = null, crtCountyName = null;
    private static WikipediaPageCache WIKI_PAGE_CACHE = WikipediaPageCache.createInstance();

    static {
        RO_NUMBER_FORMAT.setMaximumFractionDigits(2);
    }

    public static void main(String[] args) throws IOException {
        initLogging();
        Wiki rowiki = Wiki.newSession("ro.wikipedia.org");
        Wiki commonsWiki = Wiki.newSession("commons.wikimedia.org");

        try {
            collator = new RuleBasedCollator(collationDescription);
        } catch (Exception e) {
            exception = e;
        }

        Wikibase dwiki = new Wikibase();
        dwiki.setMaxLag(21);
        // Nothing is authenticated up front: each site logs in only when a write needs it, or when a read fails with an
        // authentication-related error.
        roAuth = new LazyAuth<>("ro.wikipedia", "WP_USER", "WP_PASS", rowiki, (w, user, pass) -> {
            w.setAssertionMode(Wiki.ASSERT_NONE);
            w.login(user, pass);
            w.setAssertionMode(Wiki.ASSERT_BOT);
        }, null);
        wdAuth = new LazyAuth<>("wikidata", "WD_USER", "WD_PASS", dwiki, (w, user, pass) -> w.login(user, pass),
            Wikibase::logout);
        List<String> countyCategoryMembersList =
            roRead(() -> rowiki.getCategoryMembers("Category:Județe din România", Wiki.CATEGORY_NAMESPACE));
        List<String> countyNames = new ArrayList<>();
        for (String eachArticleName : countyCategoryMembersList) {
            String countyNameNoCat = CI.removeStart(eachArticleName, "Categorie:");
            if (CS.startsWith(countyNameNoCat, "Județul")) {
                countyNames.add(trim(CI.removeStart(countyNameNoCat, "Județul")));
            }
        }

        Property captionProp = getWikibaseProperty("P2096");
        Property imageProp = getWikibaseProperty("P18");
        Property instanceOfProp = getWikibaseProperty("P31");
        Property capitalProp = getWikibaseProperty("P36");
        Property areaProp = getWikibaseProperty("P2046");
        Property altProp = getWikibaseProperty("P2044");
        Property mayorProp = getWikibaseProperty("P6");
        Property webAddrProp = getWikibaseProperty("P856");
        Property popProp = getWikibaseProperty("P1082");
        Property pointInTimeProp = getWikibaseProperty("P585");
        Property sirutaProp = getWikibaseProperty("P843");
        Property nativeLabelProp = getWikibaseProperty("P1705");
        Property regPlateProp = getWikibaseProperty("P395");

        Entity meterEnt = new Entity("Q11573");
        Entity squareKmEnt = new Entity("Q712226");

        Set<Snak> roWpReference = new HashSet<>();
        Snak statedInRoWp = new Snak();
        statedInRoWp.setProperty(getWikibaseProperty("P143"));
        statedInRoWp.setData(new Item(new Entity("Q199864")));
        roWpReference.add(statedInRoWp);

        InitializableComparator<String> roComp = new InitializableComparator<String>() {

            private String prefix;

            public InitializableComparator<String> init(String prefix) {
                this.prefix = prefix;
                return this;
            }

            public int compare(String o1, String o2) {
                return collator.compare(CS.removeStart(o1, prefix), CS.removeStart(o2, prefix));
            }
        };
        Collections.sort(countyNames, roComp.init("Județul "));

        try {
            WikidataEntitiesCache wdcache = new WikidataEntitiesCache(dwiki);
            rowiki.setMarkBot(true);
            dwiki.setMarkBot(true);

            String countyStart = null;
            boolean countyTouched = args.length < 1;
            if (args.length > 0) {
                countyStart = args[0];
            }
            for (String eachCounty : countyNames) {
                if (!countyTouched && !eachCounty.equals(countyStart)) {
                    continue;
                }
                StringBuilder coordinatesStat = new StringBuilder();
                crtCountyName = eachCounty;
                LOG.info("Starting up county {}", crtCountyName);

                Entity countyEnt = wdRead(() -> wdcache.getByArticle("rowiki", CI.prependIfMissing(crtCountyName, "Județul ")));
                Set<Claim> regPlate = countyEnt.getBestClaims(regPlateProp);
                String countySymbol = regPlate.stream().filter(c -> "statement".equals(c.getType())).map(Claim::getMainsnak)
                    .map(Snak::getData).filter(d -> d instanceof StringData).map(StringData.class::cast).findFirst()
                    .map(StringData::getValue).orElse("");

                countyTouched = true;
                List<String> categoryMembers =
                    roRead(() -> rowiki.getCategoryMembers("Category:Orașe din județul " + eachCounty, Wiki.MAIN_NAMESPACE));
                List<String> categoryMembersList = new ArrayList<>();
                categoryMembersList.addAll(categoryMembers);
                categoryMembersList
                    .addAll(roRead(() -> rowiki.getCategoryMembers("Category:Comune din județul " + eachCounty, Wiki.MAIN_NAMESPACE)));

                List<String> subcategories =
                    roRead(() -> rowiki.getCategoryMembers("Category:Orașe din județul " + eachCounty, Wiki.CATEGORY_NAMESPACE));
                List<String> subcategoriesList = new ArrayList<>();
                subcategoriesList.addAll(subcategories);
                subcategoriesList
                    .addAll(roRead(() -> rowiki.getCategoryMembers("Category:Comune din județul " + eachCounty, Wiki.CATEGORY_NAMESPACE)));
                for (String eachSubcat : subcategoriesList) {
                    String catTitle = CI.removeStart(eachSubcat, "Categorie:");
                    List<String> subarticles = roRead(() -> rowiki.getCategoryMembers(eachSubcat, Wiki.MAIN_NAMESPACE));
                    for (String eachSubarticle : subarticles) {
                        if (CS.equals(eachSubarticle, catTitle)) {
                            categoryMembersList.add(eachSubarticle);
                        }
                    }
                }

                List<String> settlementCategories = List.of("Categorie:Localități urbane din județul " + eachCounty,
                    "Categorie:Sate din județul " + eachCounty,
                    "Categorie:Subunități administrative ale județului " + eachCounty);
                String[] settlementCategoriesContent = new String[] {
                    "[[Categorie:Localități din județul " + eachCounty + "]]\n[[Categorie:Localități urbane din România|"
                        + eachCounty + "]]",
                    "[[Categorie:Localități din județul " + eachCounty + "]]\n[[Categorie:Sate din România după județ|"
                        + eachCounty + "]]",
                    "[[Categorie:Geografia județului " + eachCounty
                        + "]]\n[[Categorie:Subunități administrative ale județelor României|" + eachCounty + "]]", };
                boolean[] categories = roRead(() -> rowiki.exists(settlementCategories));

                for (int catIdx = 0; catIdx < settlementCategories.size(); catIdx++) {
                    if (!categories[catIdx]) {
                        roAuth.authenticated().edit(settlementCategories.get(catIdx), settlementCategoriesContent[catIdx],
                            "Creare categorii cu localități și subunități administrative pentru județul " + eachCounty);
                    }
                }

                String countyCapitalId = null;
                Entity countyEntity =
                    wdRead(() -> dwiki.getWikibaseItemBySiteAndTitle("rowiki", CI.prependIfMissing(eachCounty, "Județul ")));
                Set<Claim> countyCapitalClaims = countyEntity.getClaims().get(capitalProp);
                for (Claim eachCountyCapitalClaim : countyCapitalClaims) {
                    countyCapitalId = ((Item) eachCountyCapitalClaim.getMainsnak().getData()).getEnt().getId();
                }

                Collections.sort(categoryMembersList, roComp.init("Comuna "));
                Pattern countyLinkPattern = Pattern.compile("\\[\\[\\s*(J|j)udețul\\s" + eachCounty + "\\s*(\\||\\])");
                boolean communeTouched = args.length < 2;
                String communeStart = null;
                if (args.length > 1) {
                    communeStart = args[1];
                }
                for (String eachCommuneArticle : new LinkedHashSet<String>(categoryMembersList)) {
                    crtSettlementName = null;
                    Entity communeWikibaseItem = wdRead(() -> wdcache.getByArticle("rowiki", eachCommuneArticle));

                    String communeName = trim(substringBefore(CS.removeStart(
                        CS.removeEnd(CS.removeEnd(eachCommuneArticle, ", " + eachCounty), ", România"), "Comuna "), "("));
                    LOG.info("Working on commune {}, county {}", communeName, crtCountyName);
                    crtCommuneName = communeName;
                    if (!communeTouched && countyStart.equals(eachCounty) && !communeName.equals(communeStart)) {
                        continue;
                    }
                    communeTouched = true;
                    CommuneType communeType = null;
                    Set<Claim> instanceOfClaims = communeWikibaseItem.getClaims().get(instanceOfProp);
                    if (null == instanceOfClaims) {
                        continue;
                    }
                    for (Claim eachInstanceOfClaim : instanceOfClaims) {
                        Item instanceType = (Item) eachInstanceOfClaim.getMainsnak().getData();
                        if (CI.removeStart(instanceType.getEnt().getId(), "Q").equals("640364")) {
                            communeType = CommuneType.MUNICIPIU;
                            break;
                        } else if (CI.removeStart(instanceType.getEnt().getId(), "Q").equals("16858213")) {
                            communeType = CommuneType.ORAS;
                            break;
                        } else if (CI.removeStart(instanceType.getEnt().getId(), "Q").equals("659103")) {
                            communeType = CommuneType.COMUNA;
                            break;
                        }
                    }

                    if (null == communeType) {
                        continue;
                    }

                    String communeDescr = String.format("%s din județul %s, România", communeType.getTypeName(), eachCounty);
                    boolean communeChanged = false;
                    if (!CS.equals(communeWikibaseItem.getDescriptions().get("ro"), communeDescr)) {
                        wdAuth.authenticated().setDescription(communeWikibaseItem.getId(), "ro", communeDescr);
                        communeChanged = true;
                    }
                    if (!CS.equals(extractRoNameFromEntity(communeWikibaseItem), communeName)) {
                        wdAuth.authenticated().setLabel(communeWikibaseItem.getId(), "ro", communeName);
                        communeChanged = true;
                    }

                    Map<Property, Set<Claim>> communeClaims = communeWikibaseItem.getClaims();
                    Set<Claim> compositeVillagesClaims = communeClaims.get(new Property("P1383"));
                    Set<Rank> availableRanks =
                        compositeVillagesClaims.stream().map(Claim::getRank).collect(Collectors.toSet());
                    Rank biggestRank = availableRanks.contains(Rank.PREFERRED) ? Rank.PREFERRED : Rank.NORMAL;
                    compositeVillagesClaims =
                        compositeVillagesClaims.stream().filter(c -> c.getRank() == biggestRank).collect(Collectors.toSet());
                    Map<String, String> villages = new HashMap<>();
                    Map<String, String> urbanSettlements = new HashMap<>();

                    Set<Claim> capitalClaims = communeWikibaseItem.getClaims().get(new Property("P36"));
                    Claim capitalClaim = capitalClaims.stream().findFirst().get();
                    Entity capitalEntity = wdRead(() -> dwiki.getWikibaseItemById(((Item) capitalClaim.getMainsnak().getData()).getEnt()));

                    Pattern communeLinkPattern =
                        Pattern.compile("\\[\\[\\s*((C|c)omuna )?" + communeName + "(, " + eachCounty + ")?\\s*(\\||\\])");
                    Pattern countyCategoryPattern = Pattern.compile(
                        "\\[\\[Categor(y|(ie))\\:Orașe din județul " + CS.replace(eachCounty, "-", "\\-") + ".*?\\]\\]");

                    for (Claim eachCompositeVillageClaim : compositeVillagesClaims) {
                        communeChanged = processSettlement(rowiki, commonsWiki, dwiki, meterEnt, squareKmEnt, roWpReference,
                            eachCounty, countyLinkPattern, communeWikibaseItem, communeName, communeType, communeChanged,
                            villages, urbanSettlements, capitalEntity, communeLinkPattern, eachCompositeVillageClaim);
                        crtSettlementName = null;
                    }

                    WikiTemplate initialTemplate = null;
                    String initialTemplateText = null;
                    int templateAnalysisStart = 0;

                    String rocommunearticle = communeWikibaseItem.getSitelinks().get("rowiki").getPageName();
                    String pageText = roRead(() -> WIKI_PAGE_CACHE.getPageText(rowiki, rocommunearticle));
                    String initialPageText = defaultString(pageText);

                    String sirutaFromWd = null;
                    Set<Claim> sirutaClaims = communeClaims.get(sirutaProp);
                    if (null != sirutaClaims && !sirutaClaims.isEmpty()) {
                        for (Claim eachSirutaClaim : sirutaClaims) {
                            if ("statement".equals(eachSirutaClaim.getType())) {
                                sirutaFromWd = ((StringData) eachSirutaClaim.getMainsnak().getData()).getValue();
                            }
                        }
                    }

                    int previousTemplateAnalysisStart = -1;
                    do {
                        WikiTextParser initTextParser = new WikiTextParser();
                        ParseResult<PlainText> initTextParseRes =
                            initTextParser.parse(pageText.substring(templateAnalysisStart));

                        WikiTemplateParser templateParser = new WikiTemplateParser();
                        ParseResult<WikiTemplate> templateParseRes =
                            templateParser.parse(initTextParseRes.getUnparsedString());
                        initialTemplate = templateParseRes.getIdentifiedPart();
                        initialTemplateText = templateParseRes.getParsedString();

                        previousTemplateAnalysisStart = templateAnalysisStart;
                        templateAnalysisStart = templateAnalysisStart + initialTemplateText.length()
                            + initTextParseRes.getParsedString().length();
                    } while (!CI.startsWithAny(initialTemplate.getTemplateTitle(), "cutie", "casetă", "infobox",
                        "infocaseta") && templateAnalysisStart < pageText.length()
                        && previousTemplateAnalysisStart != templateAnalysisStart);

                    if (CI.startsWithAny(initialTemplate.getTemplateTitle(), "cutie", "casetă", "caseta", "infobox",
                        "infocaseta")) {
                        initialTemplate.setSingleLine(false);
                        initialTemplate.removeParam("nume");
                        initialTemplate.removeParam("județ");
                        initialTemplate.removeParam("resedinta");
                        initialTemplate.removeParam("reședința");
                        initialTemplate.removeParam("sate");
                        initialTemplate.removeParam("componență");
                        initialTemplate.removeParam("tip_așezare");
                        initialTemplate.removeParam("tip_asezare");
                        initialTemplate.removeParam("componenta");
                        if (CI.equals("Infocaseta Așezare", initialTemplate.getTemplateTitle())) {
                            if (isBlank(initialTemplate.getParams().get("nume_nativ"))
                                && isNotBlank(initialTemplate.getParams().get("alt_nume"))) {
                                initialTemplate.setParam("nume_nativ", initialTemplate.getParams().get("alt_nume"));
                                initialTemplate.removeParam("alt_nume");
                            }
                        }
                        if (initialTemplate.getParamNames().contains("infodoc")) {
                            initialTemplate.setParam("infodoc", initialTemplate.getTemplateTitle());
                        }

                        coordinatesStat.append('\n').append(crtCountyName).append(":").append(crtCommuneName);
                        verifyCoordinates(initialTemplate, coordinatesStat);

                        for (String eachParam : initialTemplate.getParamNames()) {
                            String paramValue = initialTemplate.getParams().get(eachParam);
                            if (CS.startsWithAny(eachParam, "comună", "oraș", "tip_subdiviziune", "nume_subdiviziune",
                                "pushpin")
                                || eachParam.matches("p?\\d+") || isBlank(paramValue)) {
                                initialTemplate.removeParam(eachParam);
                            } else if (CI.equals("Infocaseta Așezare", initialTemplate.getTemplateTitle())) {
                                Matcher ifMatcher = ifPattern.matcher(paramValue);
                                StringBuffer sbuf = new StringBuffer();
                                while (ifMatcher.find()) {
                                    ifMatcher.appendReplacement(sbuf, "{{subst:#if");
                                }
                                ifMatcher.appendTail(sbuf);
                                if (isNotBlank(sbuf)) {
                                    initialTemplate.setParam(eachParam, sbuf.toString());
                                }
                            }
                            if (CS.startsWith(eachParam, "sit-")) {
                                if (isNotBlank(paramValue) && (communeWikibaseItem.getClaims().containsKey(webAddrProp))
                                    || (!CS.equals("sit-adresă", eachParam)
                                        && !communeWikibaseItem.getClaims().containsKey(webAddrProp)
                                        && !initialTemplate.getParams().containsKey("sit-adresă"))) {
                                    initialTemplate.removeParam(eachParam);
                                }
                            }
                            if (CS.equals(eachParam, "altitudine")) {
                                if (isNotBlank(paramValue) && (!communeWikibaseItem.getClaims().containsKey(altProp)
                                    || null == communeWikibaseItem.getClaims().get(altProp))) {
                                    Claim altClaim =
                                        extractWdAltitudeDataFromParam(altProp, meterEnt, paramValue, roWpReference);
                                    String claimId = wdAuth.authenticated().addClaim(communeWikibaseItem.getId(), altClaim);
                                    if (null != claimId) {
                                        for (Set<Snak> eachRef : altClaim.getReferences()) {
                                            wdAuth.authenticated().addReference(claimId, new ArrayList<Snak>(eachRef));
                                        }
                                    }
                                }
                                initialTemplate.removeParam(eachParam);
                            }
                            if (CS.equals(eachParam, "suprafață_totală_km2") && isNotBlank(paramValue)) {
                                if (moveCommuneAreaToWikidata(communeWikibaseItem, areaProp, squareKmEnt, paramValue,
                                    initialTemplate.getParams().get("suprafață_note_subsol"))) {
                                    initialTemplate.removeParam(eachParam);
                                    initialTemplate.removeParam("suprafață_note_subsol");
                                }
                            }
                            if (CS.startsWith(eachParam, "lider_") && !CS.endsWith(eachParam, "_titlu")) {
                                Set<Claim> mayorClaim = communeWikibaseItem.getClaims().get(mayorProp);
                                if (null != mayorClaim && 0 < mayorClaim.size()) {
                                    initialTemplate.removeParam(eachParam);
                                }
                            }

                        }
                        removePopBlankParams(initialTemplate);
                        removeMapParamsIfFromWikidata(communeWikibaseItem, initialTemplate);
                        moveLocuitoriFieldToDemonim(initialTemplate);
                        initialTemplate.removeParam("populație");
                        initialTemplate.removeParam("recensământ");
                        initialTemplate.removeParam("populatie");
                        initialTemplate.removeParam("recensamant");
                        initialTemplate.removeParam("populație_note_subsol");
                    } else {
                        pageText = "{{Infocaseta Așezare}}" + pageText;
                        templateAnalysisStart = "{{Infocaseta Așezare}}".length();
                    }

                    String coatOfArms = initialTemplate.getParams().get("stemă");
                    Set<Claim> coatOfArmsFromWd = communeClaims.get(new Property("P94"));
                    if (null != coatOfArmsFromWd && !coatOfArmsFromWd.isEmpty()) {
                        initialTemplate.removeParam("stemă");
                    } else if (isNotEmpty(coatOfArms)) {
                        Matcher coatOfArmsMatcher = imageInInfoboxPattern.matcher(coatOfArms);
                        if (CS.contains(coatOfArms, "{{#property:P94}}")) {
                            initialTemplate.removeParam("stemă");
                        } else if (coatOfArmsMatcher.matches()) {
                            String coatOfArmsImageName = coatOfArmsMatcher.group(8);
                            Property coatOfArmsImageWikidataProperty = new Property("P94");
                            if (commonsWiki.exists(List.of("File:" + coatOfArmsImageName))[0] && !commonsWiki
                                .getCategories(List.of("File:" + coatOfArmsImageName), commonsWiki.new RequestHelper(),
                                    false)
                                .stream().map(l -> l.contains("Category:Coat of arms placeholders")).findFirst()
                                .orElse(false)) {
                                wdAuth.authenticated().addClaim(communeWikibaseItem.getId(),
                                    new Claim(coatOfArmsImageWikidataProperty, new CommonsMedia(coatOfArmsImageName)));
                                initialTemplate.removeParam("stemă");
                            }
                        }
                    } else {
                        initialTemplate.removeParam("stemă");
                    }

                    Set<Claim> communeNativeLabelClaims = communeWikibaseItem.getClaims(nativeLabelProp);
                    if (null != communeNativeLabelClaims && !communeNativeLabelClaims.isEmpty()) {
                        initialTemplate.removeParam("nume_nativ");
                    }

                    moveImageToWikidata(commonsWiki, communeWikibaseItem, initialTemplate, true);
                    if (null != sirutaFromWd) {
                        initialTemplate.removeParam("cod_clasificare");
                        initialTemplate.removeParam("tip_cod_clasificare");
                        initialTemplate.removeParam("siruta");
                    }
                    if (communeClaims.containsKey(captionProp) && null != communeClaims.get(captionProp)) {
                        Set<Claim> imagesClaims = communeClaims.get(imageProp);
                        if (imagesClaims.size() == 1) {
                            Claim imageClaim = imagesClaims.iterator().next();
                            String imageClaimId = imageClaim.getId();
                            if (null != imageClaimId) {
                                Set<Claim> imageDescriptionClaims = communeClaims.get(captionProp);
                                for (Claim eachImageDescriptionClaim : imageDescriptionClaims) {
                                    wdAuth.authenticated().addQualifier(imageClaimId, captionProp.getId(),
                                        eachImageDescriptionClaim.getValue());
                                    wdAuth.authenticated().removeClaim(eachImageDescriptionClaim.getId());
                                    communeChanged = true;
                                }
                            }
                        }
                    }

                    String articleAfterInfobox = trim(pageText.substring(templateAnalysisStart));

                    while (CS.startsWithAny(trim(articleAfterInfobox), "[[Fișier", "[[File", "[[Imagine", "[[Image",
                        "[[Categorie", "{{")) {
                        if (CS.startsWithAny(trim(articleAfterInfobox), "[[Fișier", "[[File", "[[Imagine", "[[Image",
                            "[[Categorie")) {
                            int imgIdx = 0;
                            int depth = 0;
                            do {
                                if (substring(articleAfterInfobox, imgIdx, imgIdx + 2).equals("[[")) {
                                    depth++;
                                }
                                if (substring(articleAfterInfobox, imgIdx, imgIdx + 2).equals("]]")) {
                                    depth--;
                                }
                                imgIdx++;
                            } while (depth > 0 && imgIdx < articleAfterInfobox.length() - 1);
                            articleAfterInfobox = trim(substring(articleAfterInfobox, imgIdx + 2));
                        } else if (CS.startsWith(trim(articleAfterInfobox), "{{")) {
                            articleAfterInfobox = trim(
                                substring(articleAfterInfobox, new WikiTemplate(articleAfterInfobox).getTemplateLength()));
                        }
                    }
                    if (null != initialTemplateText && null != initialTemplate.toString()) {
                        pageText = pageText.replace(initialTemplateText, initialTemplate.toString());
                    }
                    String firstParagraph = substringBefore(articleAfterInfobox, "\n");
                    String workingFirstParagraph = firstParagraph;

                    Matcher numberMatcher = manuallyFormatedNumberPattern.matcher(workingFirstParagraph);
                    StringBuffer formattedNumberBuf = new StringBuffer();
                    while (numberMatcher.find()) {
                        numberMatcher.appendReplacement(formattedNumberBuf,
                            "{{formatnum|" + numberMatcher.group(0).replaceAll("[\\.|\\s]", "") + "}}");
                    }
                    numberMatcher.appendTail(formattedNumberBuf);
                    workingFirstParagraph = formattedNumberBuf.toString();

                    // {{Introducere așezare}} lives on its own line, never inside the first line
                    boolean introTemplateElsewhere =
                        countIntroTemplates(pageText) > countIntroTemplates(firstParagraph);
                    workingFirstParagraph = removeIntroTemplate(workingFirstParagraph);

                    Matcher sentenceMatcher = sentencePattern.matcher(workingFirstParagraph);
                    List<String> firstParagraphSentences = new ArrayList<>();
                    List<String> firstParagraphRefs = new ArrayList<>();
                    while (sentenceMatcher.find()) {
                        firstParagraphSentences.add(sentenceMatcher.group(1));
                        firstParagraphRefs.add(defaultIfBlank(
                            defaultIfBlank(sentenceMatcher.group(8), sentenceMatcher.group(10)), sentenceMatcher.group(6)));
                    }

                    String qualifier = "";
                    Matcher qualifierMatcher = qualifierPattern.matcher(firstParagraphSentences.get(0));
                    if (qualifierMatcher.find()) {
                        qualifier = qualifierMatcher.group(1);
                    }
                    String communeTypeLink = "";
                    if (communeType == CommuneType.COMUNA) {
                        communeTypeLink = "o [[Comunele României|comună]]";
                    } else if (communeType == CommuneType.ORAS) {
                        communeTypeLink = "un [[Lista orașelor din România|oraș]]";
                    } else if (communeType == CommuneType.MUNICIPIU) {
                        communeTypeLink = "un [[Municipiile României|municipiu]]";
                        if (CS.prependIfMissing(countyCapitalId, "Q")
                            .equals(CS.prependIfMissing(communeWikibaseItem.getId(), "Q"))) {
                            communeTypeLink = "[[Municipiile României|municipiul]] de reședință";
                        }
                    }
                    boolean eponymousCounty = eachCounty.equalsIgnoreCase(communeName);
                    String countyLink = eponymousCounty
                        ? "în [[județul " + eachCounty + "|județul cu același nume]]"
                        : "în [[județul " + eachCounty + "]]";
                    // no comma after "cu același nume": "... al județului cu același nume din România"
                    String romaniaSeparator = eponymousCounty ? " din " : ", ";
                    if (CS.prependIfMissing(countyCapitalId, "Q")
                        .equals(CS.prependIfMissing(communeWikibaseItem.getId(), "Q"))) {
                        countyLink = "al [[" + countyEntity.getSitelinks().get("rowiki").getPageName() + "|județului "
                            + (eachCounty.equalsIgnoreCase(communeName) ? "cu același nume" : eachCounty) + "]]";
                    }

                    List<Entry<String, String>> urbanSettlementsEntryList = new ArrayList<>(urbanSettlements.entrySet());
                    List<Entry<String, String>> villagesEntryList = new ArrayList<>(villages.entrySet());
                    if (!urbanSettlementsEntryList.isEmpty() || !villagesEntryList.isEmpty()) {
                        String intro = null;

                        if (1 == villagesEntryList.size() && urbanSettlementsEntryList.isEmpty()) {
                            intro = String.format("'''%s'''%s este %s %s%s[[România]]", communeName, qualifier,
                                communeTypeLink, countyLink, romaniaSeparator);
                            if (communeType == CommuneType.COMUNA) {
                                intro = intro + String.format(", formată numai din satul de reședință%s",
                                    CS.equals(communeName, villagesEntryList.get(0).getKey()) ? " cu același nume"
                                        : String.format(", [[%s|%s]]", villagesEntryList.get(0).getValue(),
                                            villagesEntryList.get(0).getKey()));
                            }
                        } else {
                            StringBuilder villagesList = new StringBuilder();
                            Collections.sort(urbanSettlementsEntryList, new Comparator<Entry<String, String>>() {

                                public int compare(Entry<String, String> o1, Entry<String, String> o2) {
                                    return collator.compare(o1.getKey() + defaultString(o1.getValue()),
                                        o2.getKey() + defaultString(o2.getValue()));
                                }
                            });
                            if (1 == urbanSettlements.size() && 0 < villages.size()) {
                                villagesList.append(", format din localitatea componentă ");
                                if (null == urbanSettlementsEntryList.get(0).getValue()) {
                                    villagesList.append(urbanSettlementsEntryList.get(0).getKey()).append(" (reședința)");
                                } else {
                                    villagesList.append(LinkUtils.createLink(urbanSettlementsEntryList.get(0).getValue(),
                                        urbanSettlementsEntryList.get(0).getKey()));
                                }
                            } else if (1 < urbanSettlements.size()) {
                                villagesList.append(", format din localitățile componente ");
                                int idx = 0;
                                for (Map.Entry<String, String> eachSettlementEntry : urbanSettlementsEntryList) {
                                    if (idx != 0 && idx < urbanSettlementsEntryList.size() - 1) {
                                        villagesList.append(", ");
                                    } else if (idx != 0 && idx == urbanSettlementsEntryList.size() - 1) {
                                        villagesList.append(" și ");
                                    }
                                    if (null == eachSettlementEntry.getValue()) {
                                        villagesList.append(eachSettlementEntry.getKey());
                                    } else {
                                        villagesList.append(LinkUtils.createLink(eachSettlementEntry.getValue(),
                                            eachSettlementEntry.getKey()));
                                    }
                                    if (null == eachSettlementEntry.getValue() || (null != capitalEntity.getSitelinks()
                                        && null != capitalEntity.getSitelinks().get("rowiki")
                                        && CS.equals(eachSettlementEntry.getValue(),
                                            capitalEntity.getSitelinks().get("rowiki").getPageName()))) {
                                        villagesList.append(" (reședința)");
                                    }
                                    idx++;
                                }
                            }

                            if (0 < villages.size()) {
                                if (0 < urbanSettlements.size()) {
                                    villagesList.append(", și ");
                                } else if (0 == urbanSettlements.size()) {
                                    villagesList.append(", formată ");
                                }
                                villagesList.append("din sat");
                                villagesList.append(1 == villages.size() ? "ul " : "ele ");

                                Collections.sort(villagesEntryList, new Comparator<Entry<String, String>>() {

                                    public int compare(Entry<String, String> o1, Entry<String, String> o2) {
                                        return collator.compare(o1.getKey() + o1.getValue(), o2.getKey() + o2.getValue());
                                    }
                                });

                                int idx = 0;
                                for (Map.Entry<String, String> eachVillageEntry : villagesEntryList) {
                                    if (idx != 0 && idx < villagesEntryList.size() - 1) {
                                        villagesList.append(", ");
                                    } else if (idx != 0 && idx == villagesEntryList.size() - 1) {
                                        villagesList.append(" și ");
                                    }
                                    villagesList.append("[[").append(eachVillageEntry.getValue()).append('|')
                                        .append(eachVillageEntry.getKey()).append("]]");
                                    if (null == eachVillageEntry.getValue() || (null != capitalEntity.getSitelinks()
                                        && null != capitalEntity.getSitelinks().get("rowiki")
                                        && CS.equals(eachVillageEntry.getValue(),
                                            capitalEntity.getSitelinks().get("rowiki").getPageName()))) {
                                        villagesList.append(" (reședința)");
                                    }
                                    idx++;
                                }
                            }
                            intro = String.format("'''%s'''%s este %s %s%s[[România]]%s", communeName, qualifier,
                                communeTypeLink, countyLink, romaniaSeparator, villagesList);
                        }
                        List<String> newFirstParagraphSentences = new ArrayList<>();
                        List<String> newFirstParagraphRefs = new ArrayList<>();
                        newFirstParagraphSentences.add(intro);
                        newFirstParagraphRefs.add("");

                        List<String> villageLinksRegexList = new ArrayList<>();
                        Set<String> allVillagesAndSettlements = new HashSet<>();
                        allVillagesAndSettlements.addAll(villages.values());
                        allVillagesAndSettlements.addAll(urbanSettlements.values());
                        for (String eachVillageLink : allVillagesAndSettlements) {
                            if (null == eachVillageLink) {
                                continue;
                            }
                            StringBuilder villageLinkRegexBuilder = new StringBuilder();
                            villageLinkRegexBuilder.append("(\\[\\[").append(replaceEach(eachVillageLink,
                                new String[] { "(", ")", "-", "." }, new String[] { "\\(", "\\)", "\\-", "\\." }));
                            villageLinkRegexBuilder.append("((\\|.*?)|(\\]\\])))");
                            villageLinksRegexList.add(villageLinkRegexBuilder.toString());
                        }
                        String villageLinksRegexExpression =
                            0 < villageLinksRegexList.size() ? join(villageLinksRegexList, '|')
                                : "nothing should match this regex";
                        Pattern villageLinksRegex = Pattern.compile(villageLinksRegexExpression);

                        for (int sentenceIdx = 0; sentenceIdx < firstParagraphSentences.size(); sentenceIdx++) {
                            String eachOldParagraphSetence = firstParagraphSentences.get(sentenceIdx);
                            String eachOldParagraphRefs = firstParagraphRefs.get(sentenceIdx);
                            if (countyLinkPattern.matcher(eachOldParagraphSetence).find()
                                || communeLinkPattern.matcher(eachOldParagraphSetence).find()
                                || villageLinksRegex.matcher(eachOldParagraphSetence).find()
                                || eachOldParagraphSetence.contains("'''" + communeName + "'''")
                                || isEmpty(eachOldParagraphSetence)) {

                                String[] locationPart = eachOldParagraphSetence.split("(situat|aflat)ă?");
                                if (locationPart.length > 1) {
                                    String transformedLocation =
                                        String.format("Se află %s", CS.removeEnd(trim(locationPart[1]), "."));
                                    transformedLocation = transformedLocation
                                        .replaceAll("județului\\s+\\[\\[(J|j)udețul\\s+.*?(\\|.*?)?\\]\\]", "județului");
                                    transformedLocation = transformedLocation
                                        .replaceAll("\\[\\[(J|j)udețul\\s+.*?\\|județului\\s+.*?\\]\\]", "județului");
                                    transformedLocation = fullLocationPattern.matcher(transformedLocation).replaceAll("");
                                    newFirstParagraphSentences.add(transformedLocation);
                                    newFirstParagraphRefs.add("");
                                }

                                continue;
                            }
                            newFirstParagraphSentences.add(CS.removeEnd(trim(eachOldParagraphSetence), "."));
                            newFirstParagraphRefs.add(eachOldParagraphRefs);
                        }

                        StringBuilder newFirstParagraphBuilder = new StringBuilder();
                        for (int sentenceIdx = 0; sentenceIdx < newFirstParagraphSentences.size(); sentenceIdx++) {
                            String aSentence = newFirstParagraphSentences.get(sentenceIdx);
                            newFirstParagraphBuilder.append(aSentence);
                            if (!CS.startsWith(aSentence, "{{") || !CS.endsWith(aSentence, "}}")) {
                                newFirstParagraphBuilder.append('.')
                                    .append(defaultString(newFirstParagraphRefs.get(sentenceIdx)));
                            }
                            if (0 == sentenceIdx) {
                                newFirstParagraphBuilder.append(INTRO_REF);
                            }
                            newFirstParagraphBuilder.append(' ');
                        }
                        String newFirstParagraph = trim(newFirstParagraphBuilder.toString());
                        if (!introTemplateElsewhere) {
                            newFirstParagraph = newFirstParagraph + "\n" + INTRO_TEMPLATE;
                        }
                        pageText = CS.replaceOnce(pageText, firstParagraph, newFirstParagraph);

                        String sortingKey = replaceEach(communeName, new String[] { "ă", "â", "ș", "ț", "î" },
                            new String[] { "aă", "aăâ", "sș", "tț", "iî" });
                        Matcher countyCategoryMatcher = countyCategoryPattern.matcher(pageText);
                        if (countyCategoryMatcher.find()) {
                            pageText = countyCategoryMatcher
                                .replaceAll("[[Categorie:" + (communeType == CommuneType.COMUNA ? "Comune" : "Orașe")
                                    + " din județul " + eachCounty + '|' + sortingKey + "]]");
                        }

                        List<String> desiredCommuneCategories = new ArrayList<>();
                        if (communeType == CommuneType.ORAS) {
                            desiredCommuneCategories.add("Orașe din județul " + eachCounty);
                            if (urbanSettlements.containsKey(communeName)) {
                                desiredCommuneCategories.add("Localități urbane din județul " + eachCounty);
                            }
                        } else if (communeType == CommuneType.MUNICIPIU) {
                            desiredCommuneCategories.add("Municipii din România");
                            if (urbanSettlements.containsKey(communeName)) {
                                desiredCommuneCategories.add("Localități urbane din județul " + eachCounty);
                            }
                        } else {
                            desiredCommuneCategories.add("Comune din județul " + eachCounty);
                            if (1 == villages.size() && villages.containsKey(communeName)) {
                                desiredCommuneCategories.add("Sate din județul " + eachCounty);
                            }
                        }

                        pageText =
                            recategorize(pageText, new String[] { communeName }, rocommunearticle, desiredCommuneCategories);

                        pageText = rewritePoliticsAndAdministrationSection(pageText, countySymbol, communeName, communeType,
                            sirutaFromWd, communeWikibaseItem, wdcache);

                        pageText = rewriteDemographySection(pageText, eachCounty, communeName, communeType,
                            communeWikibaseItem, wdcache);

                        pageText = rereferenceSocec(pageText);

                        communeNativeLabelClaims = communeWikibaseItem.getClaims(nativeLabelProp);
                        LanguageString roNativeName = new LanguageString("ro", communeName);
                        if (null == communeNativeLabelClaims || communeNativeLabelClaims.isEmpty()) {
                            Claim roNativeNameClaim = new Claim(nativeLabelProp, roNativeName);
                            wdAuth.authenticated().addClaim(communeWikibaseItem.getId(), roNativeNameClaim);
                        }
                        Property officialNameProp = getWikibaseProperty("P1448");
                        Set<Claim> communeOfficialNameClaims = communeWikibaseItem.getClaims(officialNameProp);
                        if (SetUtils.emptyIfNull(communeOfficialNameClaims).isEmpty()) {
                            Claim roOfficialNameClaim = new Claim(officialNameProp, roNativeName);
                            wdAuth.authenticated().addClaim(communeWikibaseItem.getId(), roOfficialNameClaim);
                        }

                        if (!CS.equals(pageText, initialPageText)) {
                            roAuth.authenticated().edit(rocommunearticle, pageText,
                                "Eliminare din infocasetă parametri migrați la Wikidata sau fără valoare, recategorisit, standardizat introducerea și secțiunile Demografie și Administrație. Greșit? Raportați [[Discuție Utilizator:SlartibartfastT|aici]].");
                            WIKI_PAGE_CACHE.invalidatePage(rowiki, rocommunearticle);
                            communeChanged = true;
                        }

                    }
                    if (communeChanged) {
                        long sleeptime = 10 + Math.round(20 * Math.random());
                        LOG.info("Sleeping {}s", sleeptime);
                        Thread.sleep(1000l * sleeptime);
                    }
                }

                Path coordsLogFile =
                    Path.of(System.getProperty("java.io.tmpdir"), "wki", "coords-" + eachCounty.toLowerCase() + ".log.txt");
                coordsLogFile.getParent().toFile().mkdirs();
                Files.writeString(coordsLogFile, coordinatesStat.toString());

                WIKI_PAGE_CACHE.invalidatePagesIf(rowiki, k -> CS.endsWith(k, String.format(", %s", eachCounty)));
                LOG.info("Finished county {}", eachCounty);
            }
        } catch (WikibaseException | LoginException | ParseException | TimeoutException e) {
            LOG.error("Error filling in villages", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            LOG.info("Stopped at {}",
                Stream.of(crtSettlementName, crtCommuneName, crtCountyName).filter(Objects::nonNull).collect(joining(", ")));
            wdAuth.logoutIfLoggedIn();
        }
    }

    // Leading zeros are ignored so that padded and unpadded codes match.
    private static String normalizeCode(String code) {
        return code == null ? "" : code.trim().replaceFirst("^0+(?=.)", "");
    }

    private static BigDecimal toSquareKm(String squareMeters) {
        if (isBlank(squareMeters)) {
            return null;
        }
        try {
            return new BigDecimal(squareMeters.trim()).divide(SQUARE_METERS_PER_SQUARE_KM).setScale(2,
                RoundingMode.DOWN);
        } catch (NumberFormatException e) {
            LOG.warn("Invalid area value in dbf: {}", squareMeters);
            return null;
        }
    }

    /** Converts the amount of a Wikidata area claim to km2; null if the claim is not a convertible quantity. */
    private static Double areaClaimInSquareKm(Claim claim) {
        if (!(claim.getMainsnak().getData() instanceof Quantity qty)) {
            return null;
        }
        String unitId = qty.getUnit() == null || qty.getUnit().getEnt() == null ? null : qty.getUnit().getEnt().getId();
        if (unitId == null || CS.equals(unitId, "Q712226")) { // square kilometre
            return qty.getAmount();
        }
        if (CS.equals(unitId, "Q35852")) { // hectare
            return qty.getAmount() / 100d;
        }
        if (CS.equals(unitId, "Q25343")) { // square metre
            return qty.getAmount() / 1_000_000d;
        }
        return null;
    }

    private static Set<Snak> buildGovRoAreaReference() {
        Snak statedIn = new Snak();
        statedIn.setProperty(getWikibaseProperty("P248"));
        statedIn.setData(new Item(new Entity(AREA_SOURCE_ITEM)));

        Snak referenceUrl = new Snak();
        referenceUrl.setProperty(getWikibaseProperty("P854"));
        referenceUrl.setData(new URLData(AREA_SOURCE_URL));

        Snak retrieved = new Snak();
        retrieved.setProperty(getWikibaseProperty("P813"));
        retrieved.setData(new Time(LocalDate.now(ZoneOffset.UTC)));

        Set<Snak> reference = new LinkedHashSet<>();
        reference.add(statedIn);
        reference.add(referenceUrl);
        reference.add(retrieved);
        return reference;
    }

    private static Map<String, Map<String, String>> getDbfByCode() throws IOException {
        if (null == dbfByCode) {
            Map<String, Map<String, String>> records = new HashMap<>();
            for (Map<String, String> dbfRow : DbfReader.read(DBF_FILE, StandardCharsets.UTF_8)) {
                records.putIfAbsent(normalizeCode(dbfRow.get(DBF_CODE_COLUMN)), dbfRow);
            }
            LOG.info("Loaded {} records from {}", records.size(), DBF_FILE);
            dbfByCode = records;
        }
        return dbfByCode;
    }

    /** Area in km2 (2 decimals, rounded down) from the dbf record matching the item's SIRUTA code, or null. */
    private static BigDecimal findDbfAreaKm2(Entity communeItem) throws IOException {
        for (Claim eachSirutaClaim : SetUtils.emptyIfNull(communeItem.getClaims().get(getWikibaseProperty("P843")))) {
            if ("statement".equals(eachSirutaClaim.getType())
                && eachSirutaClaim.getMainsnak().getData() instanceof StringData siruta) {
                Map<String, String> dbfRecord = getDbfByCode().get(normalizeCode(siruta.getValue()));
                if (dbfRecord != null) {
                    return toSquareKm(dbfRecord.get(DBF_AREA_COLUMN));
                }
            }
        }
        return null;
    }

    private static boolean isGovRoAreaFootnote(String footnote) {
        return CS.contains(footnote, AREA_SOURCE_ITEM) || CS.contains(footnote, AREA_SOURCE_URL);
    }

    /** Parses a km2 value written either as a plain decimal (45.31) or in Romanian format (1.234,56); null otherwise. */
    private static BigDecimal parseInfoboxAreaKm2(String value) {
        String areaString = trim(CI.removeStart(CS.removeEnd(trim(lowerCase(value)), "}}"), "{{formatnum:"));
        try {
            if (PLAIN_DECIMAL_PATTERN.matcher(areaString).matches()) {
                return new BigDecimal(areaString);
            }
            if (RO_DECIMAL_PATTERN.matcher(areaString).matches()) {
                return new BigDecimal(CS.replace(CS.remove(areaString, "."), ",", "."));
            }
        } catch (NumberFormatException e) {
            LOG.warn("Invalid area value in infobox: {}", value);
        }
        return null;
    }

    /**
     * Moves the area of a commune/town/municipality from its infobox to Wikidata. If the infobox value is cited to the
     * data.gov.ro dataset it is used as is; otherwise the area is computed from the data.gov.ro dbf (loaded lazily).
     *
     * @return true if Wikidata now holds the area, so it can be removed from the infobox
     */
    private static boolean moveCommuneAreaToWikidata(Entity communeItem, Property areaProp, Entity squareKmEnt,
                                                     String infoboxArea, String infoboxAreaFootnote)
        throws IOException, WikibaseException {
        BigDecimal areaKm2 = null;
        if (isGovRoAreaFootnote(infoboxAreaFootnote)) {
            areaKm2 = parseInfoboxAreaKm2(infoboxArea);
            if (null == areaKm2) {
                LOG.warn("Could not parse infobox area '{}' of {} ({})", infoboxArea, communeItem.getId(), crtCommuneName);
            }
        }
        if (null == areaKm2) {
            areaKm2 = findDbfAreaKm2(communeItem);
            if (null == areaKm2) {
                LOG.warn("No dbf area found for {} ({}); leaving the area in the infobox", communeItem.getId(),
                    crtCommuneName);
                return false;
            }
        }
        return AreaUpdate.NO_DATA != updateAreaOnWikidata(communeItem, areaProp, squareKmEnt, areaKm2);
    }

    /**
     * Sets P2046 of a commune/town/municipality to the given data.gov.ro value (km2), with normal rank. Every
     * non-deprecated statement with a different value gets the deprecated rank and a P2241 qualifier. If a statement
     * with the same value already exists, it only gets the data.gov.ro reference instead of being duplicated.
     */
    private static AreaUpdate updateAreaOnWikidata(Entity communeItem, Property areaProp, Entity squareKmEnt,
                                                   BigDecimal areaKm2)
        throws IOException, WikibaseException {
        List<Claim> oldAreaClaims = SetUtils.emptyIfNull(communeItem.getClaims().get(areaProp)).stream()
            .filter(c -> "statement".equals(c.getType())).filter(c -> c.getRank() != Rank.DEPRECATED).toList();
        Claim sameAreaClaim = null;
        List<Claim> differentAreaClaims = new ArrayList<>();
        for (Claim eachOldClaim : oldAreaClaims) {
            Double oldAreaKm2 = areaClaimInSquareKm(eachOldClaim);
            if (null == sameAreaClaim && null != oldAreaKm2
                && BigDecimal.valueOf(oldAreaKm2).setScale(2, RoundingMode.HALF_UP).compareTo(areaKm2) == 0) {
                sameAreaClaim = eachOldClaim;
            } else {
                differentAreaClaims.add(eachOldClaim);
            }
        }
        deprecateAreaClaims(differentAreaClaims);

        if (null != sameAreaClaim) {
            if (hasGovRoAreaReference(sameAreaClaim)) {
                return differentAreaClaims.isEmpty() ? AreaUpdate.UNCHANGED : AreaUpdate.UPDATED;
            }
            LOG.info("Area of {} ({}) already is {} km2, adding data.gov.ro reference, deprecated {} old statement(s)",
                communeItem.getId(), crtCommuneName, areaKm2.toPlainString(), differentAreaClaims.size());
            wdAuth.authenticated().addReference(sameAreaClaim.getId(), new ArrayList<Snak>(buildGovRoAreaReference()));
            return AreaUpdate.UPDATED;
        }

        Quantity areaQty = new Quantity();
        areaQty.setAmount(areaKm2.doubleValue());
        areaQty.setUnit(new Item(squareKmEnt));
        Claim areaClaim = new Claim(areaProp, areaQty);
        areaClaim.getMainsnak().setDatatype("quantity");
        areaClaim.addReference(buildGovRoAreaReference());

        LOG.info("Setting area of {} ({}) to {} km2 from data.gov.ro, deprecated {} old statement(s)",
            communeItem.getId(), crtCommuneName, areaKm2.toPlainString(), differentAreaClaims.size());
        areaClaim.setRank(Rank.NORMAL);
        String claimId = wdAuth.authenticated().addClaim(communeItem.getId(), areaClaim);
        if (null == claimId) {
            return AreaUpdate.NO_DATA;
        }
        for (Set<Snak> eachRef : areaClaim.getReferences()) {
            wdAuth.authenticated().addReference(claimId, new ArrayList<Snak>(eachRef));
        }
        return AreaUpdate.UPDATED;
    }

    private static void deprecateAreaClaims(List<Claim> areaClaims) throws IOException, WikibaseException {
        for (Claim eachClaim : areaClaims) {
            eachClaim.setRank(Rank.DEPRECATED);
            wdAuth.authenticated().editClaim(eachClaim);
            wdAuth.authenticated().addQualifier(eachClaim.getId(), DEPRECATION_REASON_PROPERTY,
                new Item(new Entity(DEPRECATION_REASON_ITEM)));
        }
    }

    private static boolean hasGovRoAreaReference(Claim claim) {
        Property statedInProp = getWikibaseProperty("P248");
        List<Set<Snak>> references = claim.getReferences();
        // Parsed item ids are numeric, without the Q prefix
        return null != references && references.stream().flatMap(Set::stream)
            .filter(snak -> statedInProp.equals(snak.getProperty())).map(Snak::getData)
            .anyMatch(d -> d instanceof Item item && null != item.getEnt()
                && CS.equals(CI.removeStart(AREA_SOURCE_ITEM, "Q"), CI.removeStart(item.getEnt().getId(), "Q")));
    }

    /** The image shown by the infobox from Wikidata: the claim, the property it belongs to and its file name. */
    private record WikidataInfoboxImage(Property property, Claim claim, String fileName) {
    }

    /**
     * Mirrors findImageAndCaption from Modul:Wikidata, used by Modul:InfoboxSettlement: the first of
     * {@link #INFOBOX_IMAGE_PROPERTIES} that has best-ranked statements provides the image, from its first statement.
     */
    private static WikidataInfoboxImage findWikidataInfoboxImage(Entity entity) {
        for (String eachPropId : INFOBOX_IMAGE_PROPERTIES) {
            Property prop = getWikibaseProperty(eachPropId);
            List<Claim> nonDeprecatedClaims = SetUtils.emptyIfNull(entity.getClaims().get(prop)).stream()
                .filter(c -> c.getRank() != Rank.DEPRECATED).toList();
            List<Claim> bestClaims = nonDeprecatedClaims.stream().filter(c -> c.getRank() == Rank.PREFERRED).toList();
            if (bestClaims.isEmpty()) {
                bestClaims = nonDeprecatedClaims;
            }
            if (!bestClaims.isEmpty()) {
                Claim firstClaim = bestClaims.get(0);
                String fileName = firstClaim.getMainsnak().getData() instanceof CommonsMedia media
                    ? media.getFileName()
                    : null;
                return new WikidataInfoboxImage(prop, firstClaim, fileName);
            }
        }
        return null;
    }

    private static String normalizeFileName(String fileName) {
        String normalized = trim(CS.replace(defaultString(fileName), "_", " "));
        return normalized.isEmpty() ? normalized
            : normalized.substring(0, 1).toUpperCase(Locale.ROOT) + normalized.substring(1);
    }

    private static boolean hasRoCaption(Claim claim) {
        return SetUtils.emptyIfNull(claim.getQualifiers().get(getWikibaseProperty("P2096"))).stream()
            .map(Snak::getData).anyMatch(d -> d instanceof LanguageString ls && CS.equals("ro", ls.getLanguage()));
    }

    /**
     * Copies the infobox image to P18 when the item has no P18 and removes the local image (and its caption) only if it
     * has just been copied there or if it is the image the infobox already shows from Wikidata.
     */
    private static void moveImageToWikidata(Wiki commonsWiki, Entity entity, WikiTemplate template,
                                            boolean onlyPhotos)
        throws IOException, WikibaseException {
        String image = template.getParams().get("imagine");
        if (isEmpty(image)) {
            template.removeParam("imagine");
            template.removeParam("imagine_descriere");
            template.removeParam("descriere");
            template.removeParam("imagine_dimensiune");
            template.removeParam("dimensiune_imagine");
            return;
        }
        Property p18 = getWikibaseProperty("P18");
        WikidataInfoboxImage wdImage = findWikidataInfoboxImage(entity);
        if (CS.contains(image, "{{#property:P18}}")) {
            if (null != wdImage && p18.equals(wdImage.property())) {
                template.removeParam("imagine");
            }
            return;
        }
        Matcher imageMatcher = imageInInfoboxPattern.matcher(image);
        if (!imageMatcher.matches()) {
            return;
        }
        String imageName = URLDecoder.decode(imageMatcher.group(8), StandardCharsets.UTF_8);
        if ((onlyPhotos && !CI.endsWithAny(imageName, "jpg", "jpeg", "png"))
            || !commonsWiki.exists(List.of("File:" + imageName))[0]) {
            return;
        }

        String shownImageClaimId = null;
        boolean shownImageHasCaption = false;
        if (SetUtils.emptyIfNull(entity.getClaims().get(p18)).isEmpty()) {
            String newClaimId = wdAuth.authenticated().addClaim(entity.getId(), new Claim(p18, new CommonsMedia(imageName)));
            // Even if another image (e.g. P2716) takes precedence in the infobox, this one is now kept at Wikidata
            shownImageClaimId = newClaimId;
        } else if (null != wdImage && null != wdImage.fileName()
            && CS.equals(normalizeFileName(wdImage.fileName()), normalizeFileName(imageName))) {
            shownImageClaimId = wdImage.claim().getId();
            shownImageHasCaption = hasRoCaption(wdImage.claim());
        }
        if (null == shownImageClaimId) {
            LOG.info("Keeping local image {} of {}, different from the one on Wikidata", imageName, entity.getId());
            return;
        }

        String caption = sanitizeWikidataCaption(CS.replace(defaultIfEmpty(template.getParams().get("imagine_descriere"),
            template.getParams().get("descriere")), "'''", ""));
        if (isNotEmpty(caption) && !shownImageHasCaption) {
            wdAuth.authenticated().addQualifier(shownImageClaimId, "P2096", new LanguageString("ro", caption));
        }
        template.removeParam("imagine");
        template.removeParam("imagine_descriere");
        template.removeParam("descriere");
    }

    private static void verifyCoordinates(WikiTemplate initialTemplate, StringBuilder coordinatesStat) {
        Set<String> paramNames = initialTemplate.getParamNames();

        if (paramNames.contains("latd") || paramNames.contains("lat_d")) {
            List<WikiPart> latdParam =
                Stream.of("latd", "lat_d").map(initialTemplate::getParam).filter(Objects::nonNull).findFirst().get();
            coordinatesStat.append("\n    ");
            String latStr = trim(extractStringFromPartList(latdParam));
            DMSValue lat = null, lon = null;
            float latf = 0f, lonf = 0f;
            if (latStr.matches("\\d+")) {
                lat = extractDMSValue(initialTemplate, latStr, List.of("latm", "lat_m"), List.of("lats", "lat_s"));
            } else {
                latf = Float.parseFloat(latStr);
            }
            List<WikiPart> longdParam =
                Stream.of("longd", "long_d").map(initialTemplate::getParam).filter(Objects::nonNull).findFirst().get();
            String longStr = trim(extractStringFromPartList(longdParam));
            if (longStr.matches("\\d+")) {
                lon = extractDMSValue(initialTemplate, longStr, List.of("longm", "long_m"), List.of("longs", "long_s"));
            } else {
                lonf = Float.parseFloat(longStr);
            }
            if (lon != null) {
                coordinatesStat.append(lat + " N " + lon + " E");
            } else {
                coordinatesStat.append(latf + " N " + lonf + " E");
            }
        }
        if (paramNames.contains("coordonate")) {
            List<WikiPart> coordParam = initialTemplate.getParam("coordonate");
            Optional<WikiTemplate> coordTmpl =
                coordParam.stream().filter(WikiTemplate.class::isInstance).map(WikiTemplate.class::cast).findFirst();
            if (coordTmpl.isPresent()) {
                if ("coor dms".equalsIgnoreCase(coordTmpl.get().getTemplateTitle())) {
                    List<WikiPart> latdParam = coordTmpl.get().getParam("1");
                    List<WikiPart> latmParam = coordTmpl.get().getParam("2");
                    List<WikiPart> latsParam = coordTmpl.get().getParam("3");
                    List<WikiPart> longdParam = coordTmpl.get().getParam("5");
                    List<WikiPart> longmParam = coordTmpl.get().getParam("6");
                    List<WikiPart> longsParam = coordTmpl.get().getParam("7");
                    DMSValue lat = DMSValue.fromDMS(extractStringFromPartList(latdParam),
                        extractStringFromPartList(latmParam), extractStringFromPartList(latsParam));
                    DMSValue lon = DMSValue.fromDMS(extractStringFromPartList(longdParam),
                        extractStringFromPartList(longmParam), extractStringFromPartList(longsParam));
                    DMSCoordinates dms = new DMSCoordinates(lat, lon);
                    coordinatesStat.append("\n    coor dms:").append(dms.getLatitude()).append(" N ")
                        .append(dms.getLongitude()).append(" E");
                } else if ("coor dm".equalsIgnoreCase(coordTmpl.get().getTemplateTitle())) {
                    List<WikiPart> latdParam = coordTmpl.get().getParam("1");
                    List<WikiPart> latmParam = coordTmpl.get().getParam("2");
                    List<WikiPart> longdParam = coordTmpl.get().getParam("4");
                    List<WikiPart> longmParam = coordTmpl.get().getParam("5");
                    DMSValue lat =
                        DMSValue.fromDMS(extractStringFromPartList(latdParam), extractStringFromPartList(latmParam), null);
                    DMSValue lon =
                        DMSValue.fromDMS(extractStringFromPartList(longdParam), extractStringFromPartList(longmParam), null);
                    DMSCoordinates dms = new DMSCoordinates(lat, lon);
                    coordinatesStat.append("\n    coor dms:").append(dms.getLatitude()).append(" N ")
                        .append(dms.getLongitude()).append(" E");
                } else if ("coord".equalsIgnoreCase(coordTmpl.get().getTemplateTitle())) {
                    List<String> params = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8).stream().map(String::valueOf)
                        .map(s -> coordTmpl.get().getParam(s)).map(FixVillages::extractStringFromPartList)
                        .collect(Collectors.toList());
                    if (Arrays.asList(3, 4, 5).stream().map(params::get).allMatch(StringUtils::isBlank)) {
                        float lat = 0f, lon = 0f;
                        lat = Float.parseFloat(params.get(0));
                        lon = Float.parseFloat(params.get(1));
                        coordinatesStat.append("\n    coord:").append(lat).append(" N ").append(lon).append(" E");
                    } else if (StringUtils.defaultString(params.get(3)).matches("(?i)[NS]")
                        && StringUtils.defaultString(params.get(7)).matches("(?i)[EVW]")) {
                        DMSValue lat = DMSValue.fromDMS(params.get(0), params.get(1), params.get(2));
                        DMSValue lon = DMSValue.fromDMS(params.get(4), params.get(5), params.get(6));
                        DMSCoordinates dms = new DMSCoordinates(lat, lon);
                        coordinatesStat.append("\n    coord:").append(dms.getLatitude()).append(" N ")
                            .append(dms.getLongitude()).append(" E");
                    } else if (StringUtils.defaultString(params.get(2)).matches("(?i)[NS]")
                        && StringUtils.defaultString(params.get(5)).matches("(?i)[EVW]")) {
                        DMSValue lat = DMSValue.fromDMS(params.get(0), params.get(1), null);
                        DMSValue lon = DMSValue.fromDMS(params.get(3), params.get(4), null);
                        DMSCoordinates dms = new DMSCoordinates(lat, lon);
                        coordinatesStat.append("\n    coord:").append(dms.getLatitude()).append(" N ")
                            .append(dms.getLongitude()).append(" E");
                    } else if (StringUtils.defaultString(params.get(1)).matches("(?i)[NS]")
                        && StringUtils.defaultString(params.get(3)).matches("(?i)[EVW]")) {
                        float lat = 0f, lon = 0f;
                        lat = Float.parseFloat(params.get(0));
                        lon = Float.parseFloat(params.get(2));
                        coordinatesStat.append("\n    coord:").append(lat).append(" N ").append(lon).append(" E");
                    }
                } else {
                    coordinatesStat.append("Format necunoscut: " + coordTmpl.get().getTemplateTitle());
                }
            }
        }
    }

    private static DMSValue extractDMSValue(WikiTemplate initialTemplate, String degStr, List<String> minutesParams,
                                            List<String> secondsParams) {
        DMSValue dms;
        dms = new DMSValue();
        dms.setDegrees(Integer.parseInt(degStr));
        List<WikiPart> minutesParam = minutesParams.stream().map(initialTemplate::getParam).filter(Objects::nonNull)
            .findFirst().orElse(Collections.emptyList());
        String minutesStr = trim(extractStringFromPartList(minutesParam));
        if (minutesStr.matches("\\d+")) {
            dms.setMinutes(extractIntFromPartList(minutesParam));
            List<WikiPart> secondsParam = secondsParams.stream().map(initialTemplate::getParam).filter(Objects::nonNull)
                .findFirst().orElse(Collections.emptyList());
            dms.setSeconds(extractIntFromPartList(secondsParam));
        } else if (minutesStr.matches("\\d+\\.\\d+")) {
            float latmf = Float.parseFloat(minutesStr);
            dms.setMinutes((int) latmf);
            dms.setSeconds((int) (60 * (latmf - dms.getMinutes())));
        }
        return dms;
    }

    private static int extractIntFromPartList(List<WikiPart> parts) {
        return (int) Float.parseFloat(defaultIfBlank(extractStringFromPartList(parts), "0"));
    }

    private static String extractStringFromPartList(List<WikiPart> parts) {
        if (null == parts)
            return null;
        return parts.stream().map(WikiPart::toString).collect(joining());
    }

    static String rereferenceSocec(String pageText) {
        Matcher refMatcher = REF_PATTERN.matcher(pageText);
        StringBuilder replacedText = new StringBuilder();
        while (refMatcher.find()) {
            String refText = refMatcher.group(2);
            if (refText.trim().startsWith("{{")) {

                WikiTemplateParser templateParser = new WikiTemplateParser();
                ParseResult<WikiTemplate> templateParseRes = templateParser.parse(refText);
                if (null == templateParseRes) {
                    LOG.warn("Could not parse template {}", refText);
                    continue;
                }
                WikiTemplate refTemplate = templateParseRes.getIdentifiedPart();

                List<WikiPart> urlParam = refTemplate.getParam("url");
                if (null == urlParam) {
                    continue;
                }

                String url = urlParam.stream().map(Objects::toString).collect(Collectors.joining());
                URI uri = null;
                try {
                    uri = new URI(url);
                } catch (Exception e) {
                    LOG.warn("Could not parse URL {}", url);
                    continue;
                }
                String host = uri.getHost();
                String title = refTemplate.getParams().containsKey("titlu") ? refTemplate.getParams().get("titlu")
                    : refTemplate.getParams().get("title");
                if ("lcweb2.loc.gov".equals(host) && null != title && title.contains("Anuarul Socec")) {
                    String newTitle = StringUtils.substringBefore(title, "în Anuarul Socec");
                    String query = uri.getQuery();
                    final Map<String, String> queryParams = new HashMap<>();
                    Arrays.stream(query.split("&")).forEach(qp -> {
                        String[] kv = qp.split("=");
                        queryParams.put(kv[0], kv[1]);
                    });
                    int recNum = Integer.parseInt(queryParams.get("recNum"));
                    int sp = recNum + 1;

                    String part = sp < 1016 ? "4" : sp < 1016 ? "5.1" : sp < 1911 ? "5.2" : "5.3";
                    int bookPage =
                        sp < 848 ? recNum - 7 : sp < 1016 ? recNum - 849 : sp < 1911 ? recNum - 1015 : recNum - 1910;

                    WikiTemplate newTemplate = new WikiTemplate();
                    newTemplate.setTemplateTitle("Citat Anuarul Socec 1925");
                    newTemplate.setParam("titlu", StringUtils.trim(newTitle));
                    newTemplate.setParam("pagină-link", String.valueOf(sp));
                    newTemplate.setParam("pagină", String.valueOf(bookPage));
                    newTemplate.setParam("volum", part);

                    String newRefText = refMatcher.group(1) + newTemplate.toString() + "</ref>";
                    refMatcher.appendReplacement(replacedText, Matcher.quoteReplacement(newRefText));
                }
            }
        }
        refMatcher.appendTail(replacedText);

        return replacedText.toString();
    }

    private static String rewriteDemographySection(String pageText, String countySymbol, String communeName,
                                                   CommuneType communeType, Entity communeWikibaseItem,
                                                   WikidataEntitiesCache wdcache)
        throws IOException, WikibaseException {
        MongoClient client = MongoClients.create("mongodb://localhost:57017");
        MongoDatabase db = client.getDatabase("recensamant2021");
        MongoCollection<BasicDBObject> ethnCollection = db.getCollection("etnie", BasicDBObject.class);
        MongoCollection<BasicDBObject> rellCollection = db.getCollection("religie", BasicDBObject.class);

        String commIndex = String.format(communeType.getPopDataKeyFormat(), communeName.toUpperCase());

        FindIterable<BasicDBObject> ethnDataIter =
            ethnCollection.find(and(eq("county", countySymbol.toUpperCase()), eq("name", commIndex)));
        FindIterable<BasicDBObject> rellDataIter =
            rellCollection.find(and(eq("county", countySymbol.toUpperCase()), eq("name", commIndex)));
        if (null == ethnDataIter || null == ethnDataIter.first() || null == rellDataIter || null == rellDataIter.first()) {
            LOG.warn("No population data found for {}", commIndex);
            return markLegacyDemography(pageText);
        }
        BasicDBObject ethnData = ethnDataIter.first();
        BasicDBObject rellData = rellDataIter.first();
        String pieChartEthn = buildPieChart(communeName, communeType, ethnData, DemoStatType.ETNIC, null);
        String pieChartRelg = buildPieChart(communeName, communeType, rellData, DemoStatType.RELIGIOS, "clear: none;");
        String demogText =
            buildDemographyText(communeName, communeType, ethnData, rellData, communeWikibaseItem, countySymbol, wdcache);

        String chartsText = String.format("%s<div style=\"float:left\">%s%s%n</div>%n%s%s", DEMOGRAPHY_START_MARKER,
            pieChartEthn, pieChartRelg, demogText, DEMOGRAPHY_END_MARKER);

        // Delimiting comments take precedence over the legacy pie chart layout
        Matcher demoMatcher = DEMOGRAPHY_MARKED_PATTERN.matcher(pageText);
        if (!demoMatcher.find()) {
            demoMatcher = DEMOGRAPHY_TEXT_PATTERN.matcher(pageText);
        } else {
            demoMatcher.reset();
        }
        StringBuilder demoBuilder = new StringBuilder();
        while (demoMatcher.find()) {
            demoMatcher.appendReplacement(demoBuilder, Matcher.quoteReplacement(chartsText));
        }
        demoMatcher.appendTail(demoBuilder);

        pageText = demoBuilder.toString();

        return pageText;
    }

    /** Wraps demography blocks generated by older runs in the delimiting comments, leaving the content untouched. */
    private static String markLegacyDemography(String pageText) {
        if (DEMOGRAPHY_MARKED_PATTERN.matcher(pageText).find()) {
            return pageText;
        }
        return DEMOGRAPHY_TEXT_PATTERN.matcher(pageText)
            .replaceAll(m -> Matcher.quoteReplacement(DEMOGRAPHY_START_MARKER + m.group() + DEMOGRAPHY_END_MARKER));
    }

    private static String buildDemographyText(String communeName, CommuneType communeType, BasicDBObject ethnData,
                                              BasicDBObject rellData, Entity communeWikibaseItem, String countySymbol,
                                              WikidataEntitiesCache wdcache) {
        String demogIntro = buildDemographyIntro(communeName, communeType, ethnData.getLong("total"), communeWikibaseItem);
        String demogEthnPhrase = StringUtils.capitalize(buildPhrase(ethnData, DemoStatType.ETNIC, false, wdcache));
        String demogRellPhrase = "Din punct de vedere confesional, "
            + buildPhrase(rellData, DemoStatType.RELIGIOS, !ethnData.containsKey("ruși lipoveni"), wdcache);
        return String.join(" ", demogIntro, demogEthnPhrase, demogRellPhrase);
    }

    private static String buildPhrase(BasicDBObject ethnData, DemoStatType demoType, boolean forceRo,
                                      WikidataEntitiesCache wdcache) {
        TreeSet<Entry<String, Integer>> sortedElems = new TreeSet<>(new DemoEntryComparator());
        ethnData.computeIfAbsent("altele", (k) -> Integer.valueOf(0));
        for (Entry<String, Object> ent : ethnData.entrySet()) {
            if (!List.of("name", "county", "total", "_id", "necunoscută").contains(ent.getKey())) {
                sortedElems.add(new DefaultMapEntry(ent.getKey(), (Integer) ent.getValue()));
            }
        }
        Integer unknPop = (Integer) ethnData.get("necunoscută");
        Integer totPop = (Integer) ethnData.get("total");

        StringBuilder phraseBuilder = new StringBuilder();
        Optional<Entry<String, Integer>> mostPopulatedEthnMaybe = sortedElems.stream().findFirst();
        if (mostPopulatedEthnMaybe.isPresent()) {
            Entry<String, Integer> entry = mostPopulatedEthnMaybe.get();
            DemographicGroup demGroup = DemographicGroup.fromId(entry.getKey(), forceRo);
            String linkToGroup = null;
            linkToGroup = createLinkToDemGroup(wdcache, demGroup);
            if (entry.getValue() > totPop.longValue() / 2) {
                phraseBuilder.append("majoritatea locuitorilor");
            } else {
                phraseBuilder.append("cei mai mulți locuitori");
            }
            phraseBuilder.append(" sunt ").append(linkToGroup).append(" (")
                .append(RO_NUMBER_FORMAT.format(entry.getValue() / totPop.doubleValue() * 100.)).append("%)");
            if (1 == sortedElems.stream().skip(1).filter(e -> e.getValue() * 100 > totPop.longValue()).count()) {
                Entry<String, Integer> singleMinority = sortedElems.stream().skip(1).findFirst().get();
                DemographicGroup singleMinorityDemGroup = DemographicGroup.fromId(singleMinority.getKey());
                String linkToSingleMinority = createLinkToDemGroup(wdcache, singleMinorityDemGroup);
                phraseBuilder.append(", cu o minoritate de ").append(linkToSingleMinority).append(" (")
                    .append(RO_NUMBER_FORMAT.format(singleMinority.getValue() / totPop.doubleValue() * 100.)).append("%)");
            } else if (1 < sortedElems.stream().skip(1).filter(e -> e.getValue() * 100 > totPop.longValue()).count()) {
                phraseBuilder.append(", cu minorități de ");
                List<String> minoritiesDescriptions =
                    sortedElems.stream().skip(1).filter(e -> e.getValue() * 100 > totPop.longValue())
                        .map(e -> String.format("%s (%s%%)",
                            createLinkToDemGroup(wdcache, DemographicGroup.fromId(e.getKey())),
                            RO_NUMBER_FORMAT.format(e.getValue() / totPop.doubleValue() * 100.)))
                        .toList();

                phraseBuilder
                    .append(minoritiesDescriptions.stream().limit(minoritiesDescriptions.size() - 1)
                        .collect(Collectors.joining(", ")))
                    .append(" și ").append(minoritiesDescriptions.get(minoritiesDescriptions.size() - 1));
            }
            if (null != unknPop) {
                phraseBuilder.append(", iar pentru ")
                    .append(RO_NUMBER_FORMAT.format(unknPop.doubleValue() / totPop.doubleValue() * 100.))
                    .append("% nu se cunoaște apartenența ").append(demoType.getAdjective());
            }
            phraseBuilder.append(".<ref name=\"insse_2021_").append(demoType.getSingular().substring(0, 3))
                .append("\">{{Citat recensământ România 2021|tabel=").append(demoType.getTabel()).append("}}</ref>");
            return phraseBuilder.toString();
        }
        return String.format("Nu există date despre %s." + demoType.getSingular());
    }

    private static String createLinkToDemGroup(WikidataEntitiesCache wdcache, DemographicGroup demGroup) {
        try {
            String linkToGroup;
            Entity demGroupEnt = wdRead(() -> wdcache.get(demGroup.getqId()));
            if (Optional.ofNullable(demGroupEnt).map(Entity::getSitelinks).map(m -> m.containsKey("rowiki")).orElse(false)) {
                linkToGroup =
                    new WikiLink(demGroupEnt.getSitelinks().get("rowiki").getPageName(), demGroup.getId()).toString();
            } else {
                linkToGroup = new WikiTemplate().setTemplateTitle("Ill-wd").setParam("1", demGroup.getqId())
                    .setParam("3", demGroup.getId()).toString();
            }
            return linkToGroup;
        } catch (IOException | WikibaseException e) {
            LOG.error("Could not load entity for dem group {} ({})", demGroup.getId(), demGroup.getqId(), e);
        }
        return demGroup.getId();
    }

    private static String buildDemographyIntro(String communeName, CommuneType communeType, Long totalPopulation,
                                               Entity communeWikibaseItem) {
        long population2011 = -1l;
        Set<Claim> popClaims = communeWikibaseItem.getClaims(getWikibaseProperty("P1082"));
        for (Claim eachPopClaim : popClaims) {
            Map<Property, Set<Snak>> qualifiers =
                ObjectUtils.defaultIfNull(eachPopClaim.getQualifiers(), Collections.emptyMap());
            Set<Snak> pointsInTime = qualifiers.get(getWikibaseProperty("P585"));
            if (null != pointsInTime && pointsInTime.stream().map(Snak::getData).filter(Objects::nonNull)
                .filter(d -> d instanceof Time).map(Time.class::cast).map(Time::getYear).anyMatch(y -> y == 2011)) {
                population2011 = Math.round(((Quantity) eachPopClaim.getMainsnak().getData()).getAmount());
            }
        }

        String firstPart = String.format(
            "Conform [[Recensământul Populației și Locuințelor 2021 (România)|recensământului efectuat în 2021]], populația %s %s se ridică la %s",
            communeType.getTypeNameGen(), communeName,
            substPluralRo(totalPopulation, "locuitor", "locuitori", "de locuitori"));
        String comparison = (totalPopulation == population2011 ? ", la fel ca la "
            : (totalPopulation > population2011 ? ", în creștere față de " : ", în scădere față de "))
            + "[[Recensământul populației din 2011 (România)|recensământul anterior din 2011]]";
        if (totalPopulation != population2011) {
            comparison += String.format(", când fusese%s înregistra%s %s", population2011 == 1 ? "" : "ră",
                population2011 == 1 ? "t" : "ți", substPluralRo(population2011, "locuitor", "locuitori", "de locuitori"));
        }
        comparison += ".<ref name=\"insse_2011_nat\">{{Citat recensământ România 2011|tabel=8}}</ref>";
        return firstPart + comparison;
    }

    private static String substPluralRo(long number, String singular, String plural, String qualifiedPlural) {
        if (number == 1) {
            return "1 " + singular;
        }
        return String.format("%s %s", RO_NUMBER_FORMAT.format(number),
            number % 100 > 0 && number % 100 < 20 ? plural : qualifiedPlural);
    }

    private static String buildPieChart(String communeName, CommuneType communeType, BasicDBObject ethnData,
                                        DemoStatType demoType, String style) {
        Integer totalPop = ethnData.getInt("total");
        NumberFormat nf = NumberFormat.getInstance(Locale.ENGLISH);
        nf.setMaximumFractionDigits(2);

        StringBuilder ethnChartBuilder =
            new StringBuilder("{{Pie chart\n|thumb=left\n|caption=").append(StringUtils.capitalize(demoType.getPlural()));
        if (StringUtils.isNotBlank(style)) {
            ethnChartBuilder.append("\n|style=").append(style);
        }

        TreeSet<Entry<String, Integer>> sortedElems = new TreeSet<>(new DemoEntryComparator());
        ethnData.computeIfAbsent("altele", (k) -> Integer.valueOf(0));
        for (Entry<String, Object> ent : ethnData.entrySet()) {
            if (!List.of("name", "county", "total", "_id").contains(ent.getKey())) {
                sortedElems.add(new DefaultMapEntry(ent.getKey(), (Integer) ent.getValue()));
            }
        }
        int rowIdx = 1;

        Map<String, Double> printableList = new HashMap<>();
        double totalPrintablePercentage = 0.0;
        for (Map.Entry<String, Integer> ent : sortedElems) {
            double percentage = 100.0 * ent.getValue() / totalPop;
            if (percentage >= 1.0 && !"altele".equalsIgnoreCase(ent.getKey())
                || "necunoscută".equalsIgnoreCase(ent.getKey())) {
                printableList.put(ent.getKey(), percentage);
                totalPrintablePercentage += percentage;
            }
        }
        printableList.put("altele", 100.0 - totalPrintablePercentage);

        for (Map.Entry<String, Integer> ent : sortedElems) {
            if (!printableList.containsKey(ent.getKey())) {
                continue;
            }
            double percentage = printableList.get(ent.getKey());
            DemographicGroup group = DemographicGroup.fromId(ent.getKey());
            String key = StringUtils.capitalize(ent.getKey());
            String color = "#ffffff";
            if (null == group) {
                LOG.warn("Unknown group {}", ent.getKey());
            } else {
                key = StringUtils.capitalize(group.getId());
                color = group.getColor();
            }
            if (DemographicGroup.OTHERS == group) {
                key = "Alte " + demoType.getPlural();
            }
            ethnChartBuilder.append("\n|label").append(rowIdx).append('=').append(key).append("|value").append(rowIdx)
                .append('=').append(nf.format(percentage)).append("|color").append(rowIdx).append('=').append(color);
            rowIdx++;
        }
        ethnChartBuilder.append("}}");
        return ethnChartBuilder.toString();
    }

    /**
     * Modul:InfoboxSettlement falls back to P242 when "hartă" is missing, so the parameter and the ones tweaking it
     * (dimensiune_hartă, descriere_hartă) are redundant when it holds the same file as P242.
     */
    private static void removeMapParamsIfFromWikidata(Entity entity, WikiTemplate template)
        throws IOException, WikibaseException {
        // Only the unnumbered and the "1" variants are checked; "hartă2" and above are never removed
        Map<String, Boolean> sameAsWikidataBySuffix = new LinkedHashMap<>();
        Map<String, Claim> claimBySuffix = new HashMap<>();
        for (String suffix : List.of("", "1")) {
            String map = template.getParams().get("hartă" + suffix);
            if (isBlank(map)) {
                continue;
            }
            String mapName = trim(map).replaceFirst("(?i)^(fișier|file|image|imagine)\\s*:", "");
            Optional<Claim> matchingClaim =
                SetUtils.emptyIfNull(entity.getClaims().get(getWikibaseProperty("P242"))).stream()
                    .filter(c -> c.getRank() != Rank.DEPRECATED)
                    .filter(c -> c.getMainsnak().getData() instanceof CommonsMedia media
                        && CS.equals(normalizeFileName(media.getFileName()), normalizeFileName(mapName)))
                    .findFirst();
            sameAsWikidataBySuffix.put(suffix, matchingClaim.isPresent());
            matchingClaim.ifPresent(c -> claimBySuffix.put(suffix, c));
        }
        long matching = sameAsWikidataBySuffix.values().stream().filter(b -> b).count();
        boolean bothPresent = sameAsWikidataBySuffix.size() == 2;
        String keptSuffix = null;
        if (bothPresent && matching == 1) {
            keptSuffix = sameAsWikidataBySuffix.get("") ? "1" : "";
            // Make room for the surviving map as "hartă2" by shifting the numbered maps from 2 up
            Pattern numberedMapParam = Pattern.compile("(hartă|dimensiune_hartă|descriere_hartă)(\\d+)");
            template.getParamNames().stream().map(numberedMapParam::matcher).filter(Matcher::matches)
                .filter(m -> Integer.parseInt(m.group(2)) >= 2)
                .sorted((a, b) -> Integer.parseInt(b.group(2)) - Integer.parseInt(a.group(2)))
                .toList().forEach(m -> renameParam(template, m.group(0),
                    m.group(1) + (Integer.parseInt(m.group(2)) + 1)));
        }
        for (Map.Entry<String, Boolean> each : sameAsWikidataBySuffix.entrySet()) {
            if (each.getValue()) {
                Claim mapClaim = claimBySuffix.get(each.getKey());
                String caption =
                    sanitizeWikidataCaption(template.getParams().get("descriere_hartă" + each.getKey()));
                if (isNotEmpty(caption) && !hasRoCaption(mapClaim)) {
                    wdAuth.authenticated().addQualifier(mapClaim.getId(), "P2096", new LanguageString("ro", caption));
                }
                template.removeParam("hartă" + each.getKey());
                template.removeParam("dimensiune_hartă" + each.getKey());
                template.removeParam("descriere_hartă" + each.getKey());
            }
        }
        if (null != keptSuffix) {
            for (String base : List.of("hartă", "dimensiune_hartă", "descriere_hartă")) {
                renameParam(template, base + keptSuffix, base + "2");
            }
        }
    }

    static String sanitizeWikidataCaption(String caption) {
        return trim(HTML_MARKUP_PATTERN.matcher(defaultString(caption)).replaceAll(""));
    }

    private static final Pattern LOCUITORI_LABEL =
        Pattern.compile("(?i)\\s*(?:Locuitori|\\[\\[\\s*(?:[^\\]|]*\\|)?\\s*Locuitori\\s*\\]\\])\\s*");

    /** Moves the value of a free field labelled "Locuitori" (plain or linked) to "demonim", dropping the label. */
    private static void moveLocuitoriFieldToDemonim(WikiTemplate template) {
        for (String nameParam : List.copyOf(template.getParamNames())) {
            Matcher m = Pattern.compile("camp(\\d*)_gol_nume").matcher(nameParam);
            if (!m.matches() || !LOCUITORI_LABEL.matcher(defaultString(template.getParams().get(nameParam))).matches()) {
                continue;
            }
            String infoParam = "camp" + m.group(1) + "_gol_info";
            String info = template.getParams().get(infoParam);
            if (isNotBlank(info) && isNotBlank(template.getParams().get("demonim"))) {
                continue;
            }
            if (isNotBlank(info)) {
                template.setParam("demonim", trim(info));
            }
            template.removeParam(nameParam);
            template.removeParam(infoParam);
        }
    }

    private static void renameParam(WikiTemplate template, String from, String to) {
        String value = template.getParams().get(from);
        if (null != value) {
            template.removeParam(from);
            template.setParam(to, value);
        }
    }

    private static void removePopBlankParams(WikiTemplate initialTemplate) {
        Pattern popBlankNumberExtractor = Pattern.compile("population_blank(\\d+)_title");
        List<String> blankPopParamNames = initialTemplate.getParamNames().stream()
            .filter(name -> name.startsWith("population_blank")).collect(Collectors.toList());
        Set<Integer> blankPopIndexesToRemove = blankPopParamNames.stream().filter(name -> name.endsWith("_title"))
            .filter(name -> initialTemplate.getParam(name).toString().contains("Recensământul anterior")).map(name -> {
                Matcher m = popBlankNumberExtractor.matcher(name);
                if (m.matches()) {
                    return Integer.parseInt(m.group(1));
                }
                return 0;
            }).collect(Collectors.toSet());
        blankPopIndexesToRemove.stream().forEach(idx -> {
            initialTemplate.removeParam(String.format("population_blank%d", idx));
            initialTemplate.removeParam(String.format("population_blank%d_title", idx));
        });
    }

    private static boolean processSettlement(Wiki rowiki, Wiki commonsWiki, Wikibase dwiki, Entity meterEnt,
                                             Entity squareKmEnt, Set<Snak> roWpReference, String eachCounty,
                                             Pattern countyLinkPattern, Entity communeWikibaseItem, String communeName,
                                             CommuneType communeType, boolean communeChanged, Map<String, String> villages,
                                             Map<String, String> urbanSettlements, Entity capitalEntity,
                                             Pattern communeLinkPattern, Claim eachCompositeVillageClaim)
        throws IOException, WikibaseException, ParseException, UnsupportedEncodingException, LoginException,
        InterruptedException, TimeoutException {
        Item compositeVillage = (Item) eachCompositeVillageClaim.getMainsnak().getData();

        Entity villageEntity = wdRead(() -> dwiki.getWikibaseItemById(compositeVillage.getEnt()));

        String villageType = "sat";
        Set<Claim> villageInstanceOfClaims = villageEntity.getClaims().get(getWikibaseProperty("P31"));
        for (Claim eachVillageInstanceOfClaim : villageInstanceOfClaims) {
            Item villageTypeItem = (Item) eachVillageInstanceOfClaim.getMainsnak().getData();
            if (CI.removeStart(villageTypeItem.getEnt().getId(), "Q").equals("15921247")) {
                villageType = "localitate componentă";
                break;
            }
        }

        String villageName = trim(CS.removeStart(
            CS.removeEnd(CS.removeEnd(extractRoNameFromEntity(villageEntity), ", " + eachCounty), "(" + communeName + ")"),
            "Comuna "));
        crtSettlementName = villageName;
        LOG.info("Processing settlement {}, UAT {}, county {}; settlement type: {}", crtSettlementName, crtCommuneName,
            crtCountyName, villageType);

        String villageRelationWithCommune = "în comuna";
        if (communeType != CommuneType.COMUNA) {
            villageRelationWithCommune = String.format("a%s %s", "localitate componentă".equals(villageType) ? "" : "l",
                communeType.getTypeNameGen());
        }

        String villageDescr =
            String.format("%s %s %s, județul %s, România", villageType, villageRelationWithCommune, communeName, eachCounty);

        boolean villageChanged = false;
        if (!CS.equals(extractRoNameFromEntity(villageEntity), villageName)) {
            wdAuth.authenticated().setLabel(villageEntity.getId(), "ro", villageName);
            communeChanged = villageChanged = true;
        }
        if (!CS.equals(villageEntity.getDescriptions().get("ro"), villageDescr)) {
            wdAuth.authenticated().setDescription(villageEntity.getId(), "ro", villageDescr);
            communeChanged = villageChanged = true;
        }

        Map<String, String> mapToAdd = "localitate componentă".equals(villageType) ? urbanSettlements : villages;

        if (null == villageEntity.getSitelinks().get("rowiki")) {
            mapToAdd.put(villageName, null);
        } else {
            String rovillagearticle = villageEntity.getSitelinks().get("rowiki").getPageName();
            mapToAdd.put(villageName, rovillagearticle);

            if (roRead(() -> WIKI_PAGE_CACHE.pageRedirects(rowiki, rovillagearticle))) {
                LOG.info("Page {} is a redirect, skipping", rovillagearticle);
                return communeChanged;
            }

            String pageText = roRead(() -> WIKI_PAGE_CACHE.getPageText(rowiki, rovillagearticle));
            String initialPageText = defaultString(pageText);

            pageText = commentedEol.matcher(pageText).replaceAll("");

            WikiTemplate initialTemplate = null;
            String initialTemplateText = null;
            int infoboxStartPosition = 0;

            StringBuilder textBeforeInfoboxBuilder = new StringBuilder();
            List<WikiTemplate> templatesBeforeInfobox = new ArrayList<>();

            AggregatingParser aggregatingParser = new AggregatingParser();
            List<ParseResult<WikiPart>> parsedParts = aggregatingParser.parse(pageText);
            for (int partIdx = 0; partIdx < parsedParts.size(); partIdx++) {
                ParseResult<WikiPart> eachPartParseRes = parsedParts.get(partIdx);
                if (eachPartParseRes.getIdentifiedPart() instanceof WikiTemplate) {
                    WikiTemplate template = (WikiTemplate) eachPartParseRes.getIdentifiedPart();
                    if (CI.startsWithAny(template.getTemplateTitle(), "cutie", "casetă", "infobox", "infocaseta")) {
                        initialTemplate = template;
                        initialTemplateText = eachPartParseRes.getParsedString();
                        break;
                    } else {
                        templatesBeforeInfobox.add(template);
                        infoboxStartPosition += eachPartParseRes.getParsedString().length();
                    }
                } else {
                    String parsedString = eachPartParseRes.getParsedString();
                    infoboxStartPosition += parsedString.length();
                    textBeforeInfoboxBuilder.append(parsedString);
                }
            }

            if (CI.startsWithAny(initialTemplate.getTemplateTitle(), "cutie", "casetă", "caseta", "infobox", "infocaseta")) {
                initialTemplate.setSingleLine(false);
                initialTemplate.removeParam("nume");
                initialTemplate.removeParam("județ");
                initialTemplate.removeParam("resedinta");
                initialTemplate.removeParam("tip_așezare");
                initialTemplate.removeParam("tip_asezare");
                initialTemplate.removeParam("reședința");
                if (null != villageEntity.getClaims()) {
                    Set<Claim> popClaims = villageEntity.getClaims().get(getWikibaseProperty("P1082"));
                    if (null != popClaims && 0 < popClaims.size()) {
                        for (Claim eachPopClaim : popClaims) {
                            Set<Snak> pointsInTime = eachPopClaim.getQualifiers().get(getWikibaseProperty("P585"));
                            if (null != pointsInTime && 0 < pointsInTime.size()) {
                                for (Snak eachPointInTimeSnak : pointsInTime) {
                                    Time pointInTimeData = (Time) eachPointInTimeSnak.getData();
                                    if (null != pointInTimeData && pointInTimeData.getYear() >= 2011) {
                                        initialTemplate.removeParam("populație");
                                        initialTemplate.removeParam("populatie");
                                        initialTemplate.removeParam("recensământ");
                                        initialTemplate.removeParam("recensamant");
                                    }
                                }
                            }
                        }
                    }

                    Set<Claim> villageNativeLabelClaims = villageEntity.getClaims(getWikibaseProperty("P1705"));
                    if (null != villageNativeLabelClaims && !villageNativeLabelClaims.isEmpty()) {
                        initialTemplate.removeParam("nume_nativ");
                    }

                    Set<Claim> sirutaClaims = villageEntity.getClaims().get(getWikibaseProperty("P843"));
                    if (null != sirutaClaims && !sirutaClaims.isEmpty()) {
                        for (Claim eachSirutaClaim : sirutaClaims) {
                            if ("statement".equals(eachSirutaClaim.getType())) {
                                initialTemplate.removeParam("cod_clasificare");
                                initialTemplate.removeParam("tip_cod_clasificare");
                                initialTemplate.removeParam("siruta");
                            }
                        }
                    }
                }
                if (CI.equals("Infocaseta Așezare", initialTemplate.getTemplateTitle())) {
                    if (isBlank(initialTemplate.getParams().get("nume_nativ"))
                        && isNotBlank(initialTemplate.getParams().get("alt_nume"))) {
                        initialTemplate.setParam("nume_nativ", initialTemplate.getParams().get("alt_nume"));
                        initialTemplate.removeParam("alt_nume");
                    }
                }
                if (initialTemplate.getParamNames().contains("infodoc")) {
                    initialTemplate.setParam("infodoc", initialTemplate.getTemplateTitle());
                }
                for (String eachParam : initialTemplate.getParamNames()) {
                    String paramValue = initialTemplate.getParams().get(eachParam);
                    if (CS.startsWithAny(eachParam, "comună", "oraș", "tip_subdiviziune", "nume_subdiviziune",
                                "pushpin")
                        || eachParam.matches("p?\\d+") || isBlank(paramValue)) {
                        initialTemplate.removeParam(eachParam);
                    } else if (CI.equals("Infocaseta Așezare", initialTemplate.getTemplateTitle())) {
                        Matcher ifMatcher = ifPattern.matcher(paramValue);
                        StringBuffer sbuf = new StringBuffer();
                        while (ifMatcher.find()) {
                            ifMatcher.appendReplacement(sbuf, "{{subst:#if");
                        }
                        ifMatcher.appendTail(sbuf);
                        if (isNotBlank(sbuf)) {
                            initialTemplate.setParam(eachParam, sbuf.toString());
                        }
                    }
                    if (CS.startsWith(eachParam, "suprafață_totală_km2")) {
                        Property areaProp = getWikibaseProperty("P2046");
                        if (isNotBlank(paramValue) && (!villageEntity.getClaims().containsKey(areaProp)
                            || null == villageEntity.getClaims().get(areaProp))) {
                            Claim areaClaim = extractWdAreaDataFromParam(areaProp, squareKmEnt, paramValue, roWpReference);
                            String claimId = wdAuth.authenticated().addClaim(villageEntity.getId(), areaClaim);
                            if (null != claimId) {
                                for (Set<Snak> eachRef : areaClaim.getReferences()) {
                                    wdAuth.authenticated().addReference(claimId, new ArrayList<Snak>(eachRef));
                                }
                            }
                        }
                        initialTemplate.removeParam(eachParam);
                        initialTemplate.removeParam("suprafață_note_subsol");
                    }
                    if (CS.equals(eachParam, "altitudine")) {
                        Property altProp = getWikibaseProperty("P2044");
                        if (isNotBlank(paramValue) && (!villageEntity.getClaims().containsKey(altProp)
                            || null == villageEntity.getClaims().get(altProp))) {
                            Claim altClaim = extractWdAltitudeDataFromParam(altProp, meterEnt, paramValue, roWpReference);
                            String claimId = wdAuth.authenticated().addClaim(villageEntity.getId(), altClaim);
                            if (null != claimId) {
                                for (Set<Snak> eachRef : altClaim.getReferences()) {
                                    wdAuth.authenticated().addReference(claimId, new ArrayList<Snak>(eachRef));
                                }
                            }
                        }
                        initialTemplate.removeParam(eachParam);
                    }

                }
                removeMapParamsIfFromWikidata(villageEntity, initialTemplate);
                moveLocuitoriFieldToDemonim(initialTemplate);
            } else {
                pageText = "{{Infocaseta Așezare}}" + pageText;
            }

            String articleAfterInfobox = trim(substring(pageText, infoboxStartPosition + initialTemplateText.length()));
            List<String> partsAfterInfobox = new ArrayList<>();
            while (CS.startsWithAny(trim(articleAfterInfobox), "[[Fișier", "[[File", "[[Imagine", "[[Image", "[[Categorie",
                "{{")) {
                if (CS.startsWithAny(trim(articleAfterInfobox), "[[Fișier", "[[File", "[[Imagine", "[[Image",
                    "[[Categorie")) {
                    int imgIdx = 0;
                    int depth = 0;
                    do {
                        if (substring(articleAfterInfobox, imgIdx, imgIdx + 2).equals("[[")) {
                            depth++;
                        }
                        if (substring(articleAfterInfobox, imgIdx, imgIdx + 2).equals("]]")) {
                            depth--;
                        }
                        imgIdx++;
                    } while (depth > 0 && imgIdx < articleAfterInfobox.length() - 1);
                    partsAfterInfobox.add(CS.appendIfMissing(substring(articleAfterInfobox, 0, imgIdx + 1), "\n"));
                    articleAfterInfobox = trim(substring(articleAfterInfobox, imgIdx + 2));
                } else if (CS.startsWith(trim(articleAfterInfobox), "{{")) {
                    WikiTemplateParser wtp = new WikiTemplateParser();
                    ParseResult<WikiTemplate> wtpRes = wtp.parse(articleAfterInfobox);
                    WikiTemplate postInfoboxTemplate = wtpRes.getIdentifiedPart();
                    
                    partsAfterInfobox.add(CS.appendIfMissing(postInfoboxTemplate.toString(), "\n"));
                    articleAfterInfobox =
                        trim(substring(articleAfterInfobox, postInfoboxTemplate.getTemplateLength()));
                }
            }
            Property imageWikidataProperty = getWikibaseProperty("P18");
            Property captionProp = getWikibaseProperty("P2096");
            moveImageToWikidata(commonsWiki, villageEntity, initialTemplate, false);
            if (villageEntity.getClaims().containsKey(captionProp) && null != villageEntity.getClaims().get(captionProp)) {
                Set<Claim> imagesClaims = villageEntity.getClaims().get(imageWikidataProperty);
                if (imagesClaims.size() == 1) {
                    Claim imageClaim = imagesClaims.iterator().next();
                    String imageClaimId = imageClaim.getId();
                    if (null != imageClaimId) {
                        Set<Claim> imageDescriptionClaims = villageEntity.getClaims().get(captionProp);
                        for (Claim eachImageDescriptionClaim : imageDescriptionClaims) {
                            WikibaseData imageDescriptionLangString = eachImageDescriptionClaim.getValue();
                            wdAuth.authenticated().addQualifier(imageClaimId, captionProp.getId(), imageDescriptionLangString);
                            wdAuth.authenticated().removeClaim(eachImageDescriptionClaim.getId());
                            villageChanged = true;
                        }
                    }
                }
            }

            String firstParagraph;
            String restOfArticle;
            String textBeforeInfobox = textBeforeInfoboxBuilder.toString();
            if (isBlank(textBeforeInfobox)) {
                firstParagraph = substringBefore(articleAfterInfobox, "\n");
                restOfArticle = substringAfter(articleAfterInfobox, "\n");
            } else {
                firstParagraph = substringBefore(textBeforeInfobox, "\n");
                restOfArticle = substringAfter(textBeforeInfobox, "\n") + articleAfterInfobox;
            }

            if (isEmpty(firstParagraph)) {
                firstParagraph = initialTemplate.getBeforeText();
            }
            if (isEmpty(firstParagraph)) {
                firstParagraph = substringBefore(restOfArticle, "\n");
                restOfArticle = substringAfter(restOfArticle, "\n");
            }

            while (CS.startsWith(trim(firstParagraph), "{{")) {
                WikiTemplateParser extraTemplateParser = new WikiTemplateParser();
                ParseResult<WikiTemplate> extraTemplateParseRes = extraTemplateParser.parse(trim(restOfArticle));

                firstParagraph = trim(substringBefore(extraTemplateParseRes.getUnparsedString(), "\n"));
                restOfArticle =
                    substringAfter(substring(trim(restOfArticle), extraTemplateParseRes.getParsedString().length()), "\n");
            }
            while (CS.startsWith(trim(firstParagraph), "[[")) {
                int inLink = 1;
                String imageSpace = trim(firstParagraph + restOfArticle);
                int idx;
                for (idx = 1; idx < imageSpace.length() - 1 && inLink > 0; idx++) {
                    if (imageSpace.charAt(idx) == ']' && imageSpace.charAt(idx + 1) == ']') {
                        inLink--;
                        continue;
                    }
                    if (imageSpace.charAt(idx) == '[' && imageSpace.charAt(idx + 1) == '[') {
                        inLink++;
                        continue;
                    }
                }
                restOfArticle = trim(substring(imageSpace, idx + 1));
                firstParagraph = substringBefore(restOfArticle, "\n");
                restOfArticle = substringAfter(restOfArticle, "\n");
            }
            String workingFirstParagraph = firstParagraph;
            Matcher numberMatcher = manuallyFormatedNumberPattern.matcher(workingFirstParagraph);
            StringBuffer formattedNumberBuf = new StringBuffer();
            while (numberMatcher.find()) {
                numberMatcher.appendReplacement(formattedNumberBuf,
                    "{{formatnum|" + numberMatcher.group(0).replaceAll("[\\.|\\s]", "") + "}}");
            }
            numberMatcher.appendTail(formattedNumberBuf);
            workingFirstParagraph = formattedNumberBuf.toString();

            // {{Introducere așezare}} lives on its own line, never inside the first line
            boolean introTemplateElsewhere = countIntroTemplates(pageText) > countIntroTemplates(firstParagraph);
            workingFirstParagraph = removeIntroTemplate(workingFirstParagraph);

            Matcher sentenceMatcher = sentencePattern.matcher(workingFirstParagraph);
            List<String> firstParagraphSentences = new ArrayList<String>();
            List<String> firstParagraphRefs = new ArrayList<String>();
            while (sentenceMatcher.find()) {
                if (sentenceMatcher.group().isEmpty()) {
                    break; // prevent infinite loop on zero-length match
                }

                firstParagraphSentences.add(sentenceMatcher.group(1));
                firstParagraphRefs.add(defaultIfBlank(defaultIfBlank(sentenceMatcher.group(8), sentenceMatcher.group(10)),
                    sentenceMatcher.group(6)));
            }

            String qualifier = "";
            Matcher qualifierMatcher = qualifierPattern.matcher(firstParagraphSentences.get(0));
            if (qualifierMatcher.find()) {
                qualifier = qualifierMatcher.group(1);
            }

            List<ReffedSentence> newFirstParagraphSentences = new ArrayList<>();

            String villageIndefArticle = CS.startsWith(villageType, "localitate") ? "o" : "un";
            String communeLink = communeWikibaseItem.getSitelinks().get("rowiki").getPageName();
            String communeTypeForIntro = communeType.getTypeNameAcc();
            String genitiveCommuneType = communeType.getTypeNameGen();
            String in = "în";
            if (communeType != CommuneType.COMUNA) {
                communeTypeForIntro = genitiveCommuneType;
                if ("sat".equalsIgnoreCase(villageType)) {
                    in = "ce aparține";
                } else {
                    in = "a";
                }
            }
            String villageIntro = String.format("este %s %s %s [[%s|%s %s]] din [[județul %s]], [[România]]",
                villageIndefArticle, villageType, in, communeLink, communeTypeForIntro,
                CS.equals(communeName, villageName) ? "cu același nume" : communeName, eachCounty);

            String l = "sat".equalsIgnoreCase(villageType) ? "l" : "";
            String articulatedVillageType = "sat".equals(villageType) ? "satul" : "localitatea componentă";
            String residenceIntro = String.format(
                "este %s de reședință a%s [[%s|%s %s]] din [[județul %s]], [[România]]", articulatedVillageType, l,
                communeLink, genitiveCommuneType, CS.equals(communeName, villageName) ? "cu același nume" : communeName,
                eachCounty);

            String intro = CS.equals(capitalEntity.getId(), villageEntity.getId()) ? residenceIntro : villageIntro;

            newFirstParagraphSentences.add(new ReffedSentence("'''" + villageName + "'''" + qualifier + " " + intro));

            for (int sentenceIdx = 0; sentenceIdx < firstParagraphSentences.size(); sentenceIdx++) {
                String eachOldParagraphSentence = firstParagraphSentences.get(sentenceIdx);
                String eachOldParagraphRef = firstParagraphRefs.get(sentenceIdx);
                if (countyLinkPattern.matcher(eachOldParagraphSentence).find()
                    || communeLinkPattern.matcher(eachOldParagraphSentence).find()
                    || eachOldParagraphSentence.contains("'''" + villageName + "'''") || isEmpty(eachOldParagraphSentence)) {

                    String[] locationPart = eachOldParagraphSentence.split("(aflat|situat)ă?");
                    if (locationPart.length > 1) {
                        Pattern[] locationTransformerPatterns = new Pattern[] {
                            Pattern.compile("((\\[\\[județ\\]\\])|județ)ului\\s+\\[\\[(J|j)udețul\\s+.*?(\\|.*?)?\\]\\]"),
                            Pattern.compile("\\[\\[(J|j)udețul\\s+.*?\\|județului\\s+.*?\\]\\]") };
                        String transformedLocation = "Se află " + CS.removeEnd(trim(locationPart[1]), ".");
                        for (Pattern eachLocationTransformerPattern : locationTransformerPatterns) {
                            Matcher locationTransformationMatcher =
                                eachLocationTransformerPattern.matcher(transformedLocation);
                            transformedLocation = locationTransformationMatcher.replaceAll("județului");
                        }
                        transformedLocation = fullLocationPattern.matcher(transformedLocation).replaceAll("");
                        newFirstParagraphSentences.add(new ReffedSentence(transformedLocation));
                    }
                    continue;
                }
                eachOldParagraphSentence = CS.removeEnd(trim(eachOldParagraphSentence), ".");
                eachOldParagraphSentence = fullLocationPattern.matcher(eachOldParagraphSentence).replaceAll("");
                newFirstParagraphSentences.add(
                    new ReffedSentence(eachOldParagraphSentence, StringUtils.defaultIfBlank(eachOldParagraphRef, null)));
            }

            String newFirstParagraph = newFirstParagraphSentences.stream().filter(s -> !s.getText().isEmpty())
                .map(s -> s.setText(CS.appendIfMissing(s.getText(), ".")))
                .map(s -> Stream.of(s.getText(), s.getRef()).filter(StringUtils::isNotBlank).collect(joining()))
                .collect(joining(" "));
            if (!introTemplateElsewhere) {
                newFirstParagraph = newFirstParagraph + "\n" + INTRO_TEMPLATE;
            }

            // Find where articleAfterInfobox starts in pageText
            int articleAfterInfoboxStart = pageText.indexOf(articleAfterInfobox);
            if (articleAfterInfoboxStart >= 0) {
                // Replace firstParagraph only within articleAfterInfobox section
                String beforeArticle = pageText.substring(0, articleAfterInfoboxStart);
                String modifiedAfterInfobox = CS.replaceOnce(articleAfterInfobox, firstParagraph, newFirstParagraph);
                pageText = beforeArticle + modifiedAfterInfobox;
            } else {
                // Fallback to original behavior
                pageText = CS.replaceOnce(pageText, firstParagraph, newFirstParagraph);
            }

            // Store the replacement for later
            String paragraphToReplace = firstParagraph;
            String replacementParagraph = newFirstParagraph;

            // Reconstruct page in correct order
            StringBuilder reconstructedPage = new StringBuilder();

            // 1. Add maintenance templates before infobox
            if (!templatesBeforeInfobox.isEmpty()) {
                for (WikiTemplate template : templatesBeforeInfobox) {
                    reconstructedPage.append(template.toString()).append("\n");
                }
            }

            // 2. Add the infobox
            if (initialTemplate != null) {
                reconstructedPage.append(initialTemplate.toString()).append("\n");
            }
            partsAfterInfobox.stream().forEach(reconstructedPage::append);
            
            // 3. Add the new first paragraph
            reconstructedPage.append(replacementParagraph).append("\n");

            // 4. Add the rest of the article (after the old first paragraph)
            reconstructedPage.append(restOfArticle);

            pageText = reconstructedPage.toString();

            List<String> desiredCategories = new ArrayList<>();
            if (CS.startsWith(villageType, "localitate")) {
                desiredCategories.add(String.format("Localități urbane din județul %s", eachCounty));
            } else {
                desiredCategories.add(String.format("Sate din județul %s", eachCounty));
            }

            pageText =
                recategorize(pageText, new String[] { villageName, communeName }, rovillagearticle, desiredCategories);

            if (!CS.equals(pageText, initialPageText)) {
                final String storedPageText = pageText;
                RetryHelper.retry(() -> {
                    try {
                        roAuth.authenticated().edit(rovillagearticle, storedPageText,
                            "Eliminare din infocasetă parametri migrați la Wikidata sau fără valoare, revizitat introducere standard, recategorisit. Greșit? Raportați [[Discuție Utilizator:SlartibartfastT|aici]].");
                        return Boolean.TRUE;
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }, 10, () -> {
                    try {
                        roAuth.relogin();
                    } catch (Exception e) {
                        throw new RuntimeException("Relogin failed", e);
                    }});
                
                WIKI_PAGE_CACHE.invalidatePage(rowiki, rovillagearticle);
                villageChanged = true;
            }
        }

        Property nativeLabelProp = getWikibaseProperty("P1705");
        Set<Claim> villageNativeLabelClaims = villageEntity.getClaims(nativeLabelProp);
        LanguageString roNativeName = new LanguageString("ro", villageName);
        if (null == villageNativeLabelClaims || 0 == villageNativeLabelClaims.size()) {
            Claim roNativeNameClaim = new Claim(nativeLabelProp, roNativeName);
            wdAuth.authenticated().addClaim(compositeVillage.getEnt().getId(), roNativeNameClaim);
        }
        Property officialNameProp = getWikibaseProperty("P1448");
        Set<Claim> villageOfficialNameClaims = villageEntity.getClaims(officialNameProp);
        if (SetUtils.emptyIfNull(villageOfficialNameClaims).isEmpty()) {
            Claim roOfficialNameClaim = new Claim(officialNameProp, roNativeName);
            wdAuth.authenticated().addClaim(compositeVillage.getEnt().getId(), roOfficialNameClaim);
        }

        if (villageChanged) {
            long sleeptime = 10 + Math.round(10 * Math.random());
            LOG.info("Sleeping {}s", sleeptime);
            Thread.sleep(1000l * sleeptime);
        }
        return communeChanged;
    }

    private static String extractRoNameFromEntity(Entity villageEntity) {
        return Objects.toString(villageEntity.getLabels().get("ro"), villageEntity.getLabels().get("mul"));
    }

    private static final Pattern POLITICS_SECTION_PATTERN = Pattern.compile(
        "==\\s*(Politică|Politică și administrație|Administrație|Administrație și politică|Administrați(e|a) locală)\\s*==");
    private static final Pattern DEMOGRAPHY_SECTION_PATTERN =
        Pattern.compile("==\\s*(Populați(?:e|a)|Demografie)\\s*==.*?==", Pattern.DOTALL);
    private static final Pattern ALREADY_GENERATED_SECTION_PATTERN = Pattern.compile(
        "\\s?<!-- secțiune administrație -->.*?<!--sfârșit secțiune administrație-->\\s*(\\{\\{Componență politică\\s*\\|.*?\\}\\}|\\{\\|.*?\\|\\})",
        Pattern.DOTALL);
    private static final Pattern ALREADY_GENERATED_MODIFIED_SECTION_PATTERN = Pattern.compile(
        "\\s?<!--\\s*secțiune administrație modificată manual\\s*-->.*?<!--sfârșit secțiune administrație-->\\s*\\{\\{Componență politică\\s*\\|.*?\\}\\}",
        Pattern.DOTALL);
    private static final Pattern CATEGORY_PATTERN =
        Pattern.compile("\\[\\[(?:C|c)ategor(?:y|ie):([^\\]\\|]*)(?:\\|(.*?))?\\]\\]");
    private static LazyAuth<Wiki> roAuth;
    private static LazyAuth<Wikibase> wdAuth;

    /** Read on ro.wikipedia; logs in only if the read fails for authentication reasons. */
    private static <T> T roRead(LazyAuth.ThrowingSupplier<T> operation) throws IOException {
        return roAuth.read(operation);
    }

    /** Read on Wikidata; logs in only if the read fails for authentication reasons. */
    private static <T> T wdRead(LazyAuth.ThrowingSupplier<T> operation) throws IOException, WikibaseException {
        return wdAuth.read(operation);
    }

    private static String recategorize(String pageText, String[] namingChain, String articleTitle,
                                       List<String> desiredCategories) {
        StringBuffer sbuf = new StringBuffer();
        Matcher categoryMatcher = CATEGORY_PATTERN.matcher(pageText);

        int catLocation = -1;
        while (categoryMatcher.find()) {
            String catName = categoryMatcher.group(1);
            String catKey = categoryMatcher.group(2);

            if (catLocation < 0) {
                catLocation = categoryMatcher.start();
            }
            if (CS.startsWith(catName, "Localități din județul ")) {
                categoryMatcher.appendReplacement(sbuf, "");
                continue;
            }
            String newCatName = catName;
            String newCatKey = catKey;
            if (articleTitle.equals(catName)) {
                newCatKey = " ";
            } else {
                newCatKey = join(namingChain, ", ");
            }
            desiredCategories.remove(newCatName);

            StringBuilder newCatCode = new StringBuilder("[[Categorie:");
            newCatCode.append(newCatName);
            newCatCode.append('|');
            newCatCode.append(newCatKey);
            newCatCode.append("]]");

            categoryMatcher.appendReplacement(sbuf, newCatCode.toString());
        }
        categoryMatcher.appendTail(sbuf);
        for (String eachNewCat : desiredCategories) {
            StringBuilder newCatCode = new StringBuilder("[[Categorie:");
            newCatCode.append(eachNewCat);
            newCatCode.append('|');
            newCatCode.append(join(namingChain, ", "));
            newCatCode.append("]]\n");
            if (0 <= catLocation) {
                sbuf.insert(catLocation, newCatCode.toString());
            } else {
                sbuf.append(newCatCode.toString());
            }
        }

        return sbuf.toString();
    }

    private static String rewritePoliticsAndAdministrationSection(String pageText, String countySymbol, String communeName,
                                                                  CommuneType communeType, String siruta, Entity communeItem,
                                                                  WikidataEntitiesCache wdcache)
        throws IOException, WikibaseException {
        String communeNameRegexForMongo = CS.replace(communeName, "ș", "(ș|ş)");
        communeNameRegexForMongo = CS.replace(communeNameRegexForMongo, "ț", "[țţ]");
        communeNameRegexForMongo = CS.replace(communeNameRegexForMongo, "Ș", "[ȘŞ]");
        communeNameRegexForMongo = CS.replace(communeNameRegexForMongo, "Ț", "[ȚŢ]");
        communeNameRegexForMongo = CS.replace(communeNameRegexForMongo, "â", "[âî]");
        communeNameRegexForMongo =
            replaceEach(communeNameRegexForMongo, new String[] { " ", "-" }, new String[] { "( |\\-)", "( |\\-)" });
        communeNameRegexForMongo = "^" + communeNameRegexForMongo + "$";

        int replacePosition = -1, insertPosition = -1;
        Matcher politicsSectionMatcher = POLITICS_SECTION_PATTERN.matcher(pageText);
        String politicsSectionTitle = "== Politică și administrație ==";
        if (politicsSectionMatcher.find()) {
            replacePosition = politicsSectionMatcher.start();
            politicsSectionTitle = politicsSectionMatcher.group();
        }

        if (replacePosition < 0) {
            Matcher demographySectionMatcher = DEMOGRAPHY_SECTION_PATTERN.matcher(pageText);
            if (demographySectionMatcher.find()) {
                insertPosition = demographySectionMatcher.end() - "==".length();
            }
        }

        MongoClient mongoClient = MongoClients.create("mongodb://localhost:57017");
        MongoDatabase electionsDb = mongoClient.getDatabase("elections2024");
        MongoCollection<Document> electionsColl = electionsDb.getCollection("cl");
        FindIterable<Document> electionResultsItrble = electionsColl.find(eq("siruta", siruta));
        electionResultsItrble.sort(new BasicDBObject("seats", -1));

        final List<Object[]> electionResults = new ArrayList<Object[]>();
        electionResultsItrble.forEach(t -> {
            Object[] crtResult = new Object[3];
            crtResult[0] = t.getString("shortName");
            crtResult[1] = t.getString("fullName");
            crtResult[2] = t.get("seats");
            electionResults.add(crtResult);
        });

        mongoClient.close();

        WikiTemplate councillorsTemplate = new WikiTemplate();
        councillorsTemplate.setSingleLine(false);
        councillorsTemplate.setTemplateTitle("Componență politică");
        councillorsTemplate.setParam("eticheta_compoziție", "Componența Consiliului");
        councillorsTemplate.setParam("eticheta_mandate", "Consilieri");
        int mandatesCount = 0;
        for (int i = 0; i < electionResults.size(); i++) {
            Object[] eachResult = electionResults.get(i);
            mandatesCount += (Integer) eachResult[2];
            councillorsTemplate.setParam("nume_scurt" + String.valueOf(1 + i), eachResult[0].toString());
            councillorsTemplate.setParam("nume_complet" + String.valueOf(1 + i), eachResult[1].toString());
            councillorsTemplate.setParam("mandate" + String.valueOf(1 + i), eachResult[2].toString());
        }

        String partyIntro = "";
        Set<Claim> mayors = communeItem.getClaims().get(getWikibaseProperty("P6"));
        Claim mayorClaim = null;
        for (Claim eachMayorClaim : mayors) {
            if (null == mayorClaim || Rank.PREFERRED.equals(eachMayorClaim.getRank())) {
                mayorClaim = eachMayorClaim;
            }
        }
        if (null != mayorClaim) {
            Item mayorItem = (Item) mayorClaim.getValue();
            Entity mayorEnt = wdRead(() -> wdcache.get(mayorItem.getEnt()));
            Set<Claim> partyClaims = mayorEnt.getClaims().get(getWikibaseProperty("P102"));
            Claim partyClaim = null;
            for (Claim eachPartyClaim : partyClaims) {
                if (null == partyClaim || Rank.PREFERRED.equals(eachPartyClaim.getRank())) {
                    partyClaim = eachPartyClaim;
                }
            }
            if (null != partyClaim) {
                Entity partyEnt = ((Item) partyClaim.getValue()).getEnt();
                if (null != partyEnt && !partyEnt.getId().endsWith("327591")) {
                    partyIntro = "de la";
                }
            }
        }
        String section = String.format(
            "%n<!-- secțiune administrație -->%s %s este administrat%s de un primar și un consiliu local compus din %d consilieri. Primarul, {{Date înlănțuite de la Wikidata|P6}}, %s {{Date înlănțuite de la Wikidata|P6|P102}}, este în funcție din {{Date înlănțuite de la Wikidata|P6|_P580}}. Începând cu [[Alegeri locale în România, 2024|alegerile locale din 2024]], consiliul local are următoarea componență pe partide politice:<ref>{{Citat web|url=https://prezenta.roaep.ro/locale09062024/data/json/sicpv/pv/pv_%s_final.json|format=Json|titlu=Rezultatele finale ale alegerilor locale din 2024 |publisher=Autoritatea Electorală Permanentă|accessdate=2024-10-23}}</ref><!--sfârșit secțiune administrație-->%n%s",
            StringUtils.capitalize(communeType.getTypeNameAcc()), communeName, communeType.isFeminine() ? "ă" : "",
            mandatesCount, partyIntro, StringUtils.lowerCase(countySymbol), councillorsTemplate);

        if (replacePosition >= 0) {
            Matcher alreadyGeneratedAndManuallyModifiedSectionMatcher =
                ALREADY_GENERATED_MODIFIED_SECTION_PATTERN.matcher(pageText);
            if (alreadyGeneratedAndManuallyModifiedSectionMatcher.find(replacePosition)) {
                return pageText;
            }
            Matcher alreadyGeneratedSectionMatcher = ALREADY_GENERATED_SECTION_PATTERN.matcher(pageText);
            StringBuffer sbuf = new StringBuffer();
            boolean foundOldSection = false;
            if (alreadyGeneratedSectionMatcher.find(replacePosition)) {
                alreadyGeneratedSectionMatcher.appendReplacement(sbuf, section);
                foundOldSection = true;
            }
            alreadyGeneratedSectionMatcher.appendTail(sbuf);
            pageText = sbuf.toString();
            if (!foundOldSection) {
                sbuf = new StringBuffer(pageText);
                sbuf.insert(politicsSectionMatcher.end(), section);
            }
            pageText = sbuf.toString().trim();
        } else if (insertPosition > 0) {
            StringBuilder sbuf = new StringBuilder(pageText);
            sbuf.insert(insertPosition, politicsSectionTitle + section + '\n');
            pageText = sbuf.toString().trim();
        } else {
            StringBuilder sbuf = new StringBuilder(pageText);
            sbuf.append(politicsSectionTitle).append(section).append('\n');
            pageText = sbuf.toString().trim();
        }

        return pageText;
    }

    private static Claim extractWdAltitudeDataFromParam(Property prop, Entity meterEnt, String data,
                                                        Set<Snak> baseReferences) {
        Matcher rangeMatcher = numberRangePattern.matcher(data);
        List<String> numbersIdenfifiedList = new ArrayList<String>();
        if (rangeMatcher.find()) {
            numbersIdenfifiedList.add(rangeMatcher.group(1));
            if (isNotBlank(rangeMatcher.group(2))) {
                numbersIdenfifiedList.add(rangeMatcher.group(3));
            }
        }

        String ref = null;
        Matcher simpleRefMatcher = simpleRefPattern.matcher(data);
        if (simpleRefMatcher.find()) {
            ref = simpleRefMatcher.group(1);
            data = CS.replace(data, simpleRefMatcher.group(0), "");
        }

        Quantity altQty = new Quantity();
        double[] alt = new double[numbersIdenfifiedList.size()];
        for (int i = 0; i < numbersIdenfifiedList.size(); i++) {
            alt[i] = Double.parseDouble(trim(numbersIdenfifiedList.get(i)));
        }
        if (alt.length == 0) {
            return null;
        }
        double avgAlt = 0.0d;
        avgAlt = (alt.length > 1) ? ((alt[0] + alt[1]) / 2.0d) : alt[0];
        altQty.setAmount(avgAlt);
        altQty.setLowerBound((alt.length > 1) ? alt[0] : alt[0] - 1.0d);
        altQty.setUpperBound(alt.length == 1 ? (alt[0] + 1.0d) : alt[1]);
        altQty.setUnit(new Item(meterEnt));
        Claim altClaim = new Claim(prop, altQty);
        altClaim.getMainsnak().setDatatype("quantity");

        Set<Set<Snak>> refs = new HashSet<Set<Snak>>();
        refs.add(baseReferences);
        if (null != ref) {
            if (CI.startsWith(trim(ref), "google earth")) {
                Set<Snak> newRef = new HashSet<Snak>();
                Snak statedInGgErth = new Snak();
                statedInGgErth.setProperty(getWikibaseProperty("P143"));
                statedInGgErth.setData(new Item(new Entity("Q42274")));
                newRef.add(statedInGgErth);
                refs.add(newRef);
            }
        }
        for (Set<Snak> eachRef : refs) {
            altClaim.addReference(eachRef);
        }

        return altClaim;
    }

    private static Claim extractWdAreaDataFromParam(Property areaProp, Entity squareKmEnt, String data,
                                                    Set<Snak> baseReferences)
        throws ParseException {
        Quantity areaQty = new Quantity();
        String areaString = trim(CI.removeStart(CS.removeEnd(trim(lowerCase(data)), "}}"), "{{formatnum:"));
        double area = 0d;
        Matcher roFormatedNumberMatcher = roFormattedNumberStringRegex.matcher(areaString);
        Matcher simpleRefMatcher = simpleRefPattern.matcher(areaString);
        Matcher numberRangeMatcher = numberRangePattern.matcher(areaString);
        String ref = null;
        if (roFormatedNumberMatcher.find()) {
            NumberFormat nf = NumberFormat.getNumberInstance(Locale.of("ro"));
            area = nf.parse(roFormatedNumberMatcher.group(0)).doubleValue();
        } else if (simpleRefMatcher.find()) {
            ref = simpleRefMatcher.group(1);
            areaString = CS.replace(areaString, simpleRefMatcher.group(0), "");
            area = Double.parseDouble(areaString);
        } else if (numberRangeMatcher.find()) {
            area = Double.parseDouble(numberRangeMatcher.group(1));
        } else {
            area = Double.parseDouble(areaString);
        }
        areaQty.setAmount(area);
        areaQty.setUpperBound(area + 0.01d);
        areaQty.setLowerBound(area - 0.01d);
        areaQty.setUnit(new Item(squareKmEnt));
        Claim areaClaim = new Claim(areaProp, areaQty);
        areaClaim.getMainsnak().setDatatype("quantity");

        Set<Set<Snak>> refs = new HashSet<Set<Snak>>();
        refs.add(baseReferences);
        if (null != ref) {
            if (CI.startsWith(trim(ref), "google earth")) {
                Set<Snak> newRef = new HashSet<Snak>();
                Snak statedInGgErth = new Snak();
                statedInGgErth.setProperty(getWikibaseProperty("P143"));
                statedInGgErth.setData(new Item(new Entity("Q42274")));
                newRef.add(statedInGgErth);
                refs.add(newRef);
            }
        }
        for (Set<Snak> eachRef : refs) {
            areaClaim.addReference(eachRef);
        }
        return areaClaim;
    }

    private static String getHistoricalRegionLink(String settlement, String commune, String county) {
        if (Arrays.asList("Iași", "Vaslui").contains(trim(county))) {
            return MOLDOVA_LINK;
        }
        if (Arrays.asList("Constanța", "Tulcea").contains(trim(county))) {
            return "[[Dobrogea de Nord|Dobrogea]]";
        }
        if (Arrays.asList("Brăila", "Buzău", "Ialomița", "Călărași", "Prahova", "Ilfov", "Giurgiu", "Dâmbovița", "Argeș")
            .contains(trim(county))) {
            return MUNTENIA_LINK;
        }
        if (Arrays.asList("Dolj", "Gorj").contains(trim(county))) {
            return "[[Oltenia]]";
        }
        if (Arrays.asList("Timiș").contains(trim(county))) {
            return BANAT_LINK;
        }
        if (Arrays.asList("Covasna", "Harghita", "Mureș", "Bistrița-Năsăud", "Sibiu", "Alba", "Cluj")
            .contains(trim(county))) {
            return TRANSYLVANIA_LINK;
        }
        if ("Bihor".equalsIgnoreCase(trim(county))) {
            return CRISANA_LINK;
        }

        // counties broken between regions:
        // Moldova-Transilvania
        if ("Neamț".equalsIgnoreCase(trim(county))) {
            if (Arrays.asList("Bicazu Ardelean", "Bicaz-Chei", "Dămuc").contains(commune)) {
                return TRANSYLVANIA_LINK;
            } else {
                return MOLDOVA_LINK;
            }
        }

        if ("Bacău".equalsIgnoreCase(trim(county))) {
            if (Arrays.asList("Ghimeș-Făget").contains(commune) || Arrays.asList("Poiana Sărată").contains(settlement)
                || "Agăș".equals(commune) && "Coșnea".equals(settlement)
                || "Palanca".equals(commune) && Arrays.asList("Pajiștea", "Cădărești").contains(settlement)) {
                return TRANSYLVANIA_LINK;
            } else {
                return MOLDOVA_LINK;
            }
        }
        // Moldova-Muntenia
        if ("Vrancea".equalsIgnoreCase(trim(county))) {
            if (Arrays.asList("Andreiașu de Jos", "Bălești", "Bordești", "Broșteni", "Câmpineanca", "Cârligele", "Chiojdeni",
                "Ciorăști", "Cotești", "Dumbrăveni", "Dumitrești", "Golești", "Gologanu", "Gugești", "Gura Caliței", "Jitia",
                "Măicănești", "Milcovul", "Obrejița", "Poiana Cristei", "Popești", "Sihlea", "Slobozia Bradului",
                "Slobozia Ciorăști", "Tâmboești", "Tătăranu", "Urechești", "Vârteșcoiu", "Vintileasca")
                .contains(trim(commune))) {
                return MUNTENIA_LINK;
            } else if (Arrays.asList("Mera").contains(trim(commune))) {
                if (null == settlement) {
                    return "la limita între regiunile istorice " + join(Arrays.asList(MOLDOVA_LINK, MUNTENIA_LINK), " și ");
                }
                if (Arrays.asList("Roșioara", "Vulcăneasa").contains(trim(settlement))) {
                    return MUNTENIA_LINK;
                }
            } else if (Arrays.asList("Focșani", "Vulturu").contains(trim(commune))) {
                if (null == settlement) {
                    return "la limita între regiunile istorice " + join(Arrays.asList(MOLDOVA_LINK, MUNTENIA_LINK), " și ");
                } else if (settlement.contains("Munteni") || Arrays.asList("Hângulești", "Maluri").contains(settlement)) {
                    return MUNTENIA_LINK;
                }
            }
            return MOLDOVA_LINK;
        }
        if ("Galați".equalsIgnoreCase(trim(county))) {
            if ("Nămoloasa".equalsIgnoreCase(trim(commune))) {
                if (null == settlement) {
                    return "la limita între regiunile istorice " + join(Arrays.asList(MOLDOVA_LINK, MUNTENIA_LINK), " și ");
                } else if ("Crângeni".equals(settlement)) {
                    return MUNTENIA_LINK;
                }
            }
            return MOLDOVA_LINK;
        }

        // Muntenia-Oltenia
        if ("Teleorman".equalsIgnoreCase(trim(county))) {
            if ("Islaz".equalsIgnoreCase(commune)) {
                return "[[Oltenia]]";
            }
            return MUNTENIA_LINK;
        }
        if ("Vâlcea".equalsIgnoreCase(trim(county))) {
            if (Arrays.asList("Berislăvești", "Boișoara", "Budești", "Dăești", "Dănicei", "Drăgoești", "Galicea", "Golești",
                "Milcoiu", "Nicolae Bălcescu", "Olanu", "Perișani", "Racovița", "Runcu", "Sălătrucel", "Stoilești",
                "Titești").contains(trim(commune))) {
                return MUNTENIA_LINK;
            } else if (Arrays.asList("Câineni").contains(trim(commune))) {
                if (Arrays.asList("Câinenii Mici", "Greblești", "Priloage").contains(trim(settlement))) {
                    return MUNTENIA_LINK;
                }
            }
            return "[[Oltenia]]";
        }
        if ("Olt".equalsIgnoreCase(trim(county))) {
            if (Arrays.asList("Bălteni", "Bărăști", "Brebeni", "Colonești", "Corbu", "Coteana", "Crâmpoia", "Cungrea",
                "Curtișoara", "Dăneasa", "Dobroteasa", "Făgețelu", "Ghimpețeni", "Icoana", "Ipotești", "Izvoarele",
                "Leleasca", "Mărunței", "Mihăești", "Milcov", "Movileni", "Nicolae Titulescu", "Oporelu", "Optași-Măgura",
                "Perieți", "Poboru", "Potcoava", "Priseaca", "Radomirești", "Sâmburești", "Sârbii-Măgura", "Schitu",
                "Scornicești", "Seaca", "Slatina", "Spineni", "Sprâncenata", "Stoicănești", "Șerbănești", "Tătulești",
                "Teslui", "Topana", "Tufeni", "Vâlcele", "Valea Mare", "Văleni", "Verguleasa", "Vitomirești", "Vulturești",
                "Drăgănești-Olt").contains(trim(commune))) {
                return MUNTENIA_LINK;
            } else if (Arrays.asList("Câineni").contains(trim(commune))) {
                if (Arrays.asList("Câinenii Mici", "Greblești", "Priloage").contains(trim(settlement))) {
                    return MUNTENIA_LINK;
                }
            }
            return "[[Oltenia]]";
        }
        // Oltenia-Banat
        if ("Mehedinți".equalsIgnoreCase(trim(county))) {
            if (Arrays.asList("Dubova", "Eșelnița", "Svinița", "Orșova").contains(trim(commune))) {
                return BANAT_LINK;
            }
            return "[[Oltenia]]";
        }
        // Banat-Transilvania
        if ("Caraș-Severin".equalsIgnoreCase(trim(county))) {
            if (Arrays.asList("Băuțar").contains(trim(commune))) {
                return TRANSYLVANIA_LINK;
            }
            return BANAT_LINK;
        }
        if ("Hunedoara".equalsIgnoreCase(trim(county))) {
            if ("Zam".equalsIgnoreCase(trim(commune))) {
                if (Arrays.asList("Sălciva", "Pojoga").contains(settlement)) {
                    return BANAT_LINK;
                }
            }
            return TRANSYLVANIA_LINK;
        }
        // Banat-Crișana
        if ("Arad".equalsIgnoreCase(trim(county))) {
            if (Arrays.asList("Bata", "Birchiș", "Fântânele", "Felnac", "Frumușeni", "Șagu", "Secusigiu", "Șiștarovăț",
                "Ususău", "Vinga", "Zăbrani", "Zădăreni").contains(trim(commune))) {
                return BANAT_LINK;
            } else if (Arrays.asList("Bârzava", "Conop", "Săvârșin").contains(trim(commune))) {
                if (Arrays.asList("Lalașinț", "Belotinț", "Căprioara", "Chelmac", "Valea Mare").contains(settlement)) {
                    return BANAT_LINK;
                }
                return "la limita între regiunile istorice " + join(Arrays.asList(BANAT_LINK, CRISANA_LINK), " și ");
            } else if ("Arad".equalsIgnoreCase(trim(commune))) {
                return "la limita între regiunile istorice " + join(Arrays.asList(BANAT_LINK, CRISANA_LINK), " și ");
            }
            return CRISANA_LINK;
        }
        // Crișana-Sătmar/Maramureș
        if ("Satu Mare".equalsIgnoreCase(trim(county))) {
            return TRANSYLVANIA_LINK;
        }
        if ("Maramureș".equalsIgnoreCase(trim(county))) {
            return TRANSYLVANIA_LINK;
        }
        if ("Sălaj".equalsIgnoreCase(trim(county))) {
            return TRANSYLVANIA_LINK;
        }
        // Transilvania-Muntenia
        if ("Brașov".equalsIgnoreCase(trim(county))) {
            if (null == settlement && "Predeal".equalsIgnoreCase(commune)) {
                return "la limita între regiunile istorice " + join(Arrays.asList(MUNTENIA_LINK, TRANSYLVANIA_LINK), " și ");
            }
            return TRANSYLVANIA_LINK;
        }
        // Bucovina - Moldova
        if ("Botoșani".equalsIgnoreCase(trim(county))) {
            if ("Mihăileni".equalsIgnoreCase(trim(commune))) {
                if (Arrays.asList("Rogojești").contains(trim(settlement))) {
                    return BUCOVINA_LINK;
                }
                if (null == settlement) {
                    return "la limita între regiunile istorice " + join(Arrays.asList(MOLDOVA_LINK, BUCOVINA_LINK), " și ");
                }
            }
            if ("Cândești".equalsIgnoreCase(trim(commune))) {
                if ("Cândești".equalsIgnoreCase(trim(settlement))) {
                    return BUCOVINA_LINK;
                }
                if (null == settlement) {
                    return "la limita între regiunile istorice " + join(Arrays.asList(MOLDOVA_LINK, BUCOVINA_LINK), " și ");
                }
            }
            return MOLDOVA_LINK;
        }
        if ("Suceava".equalsIgnoreCase(trim(county))) {
            if (Arrays
                .asList("Adâncata", "Baia", "Bogdănești", "Boroaia", "Broșteni", "Crucea", "Dolhești", "Drăgușeni",
                    "Dumbrăveni", "Fântâna Mare", "Fântânele", "Forăști", "Grămești", "Hănțești", "Hârtop", "Horodniceni",
                    "Mălini", "Panaci", "Preutești", "Rădășeni", "Râșca", "Siminicea", "Slatina", "Vadu Moldovei", "Verești",
                    "Vulturești", "Zamostea", "Zvoriștea", "Dolhasca", "Fălticeni", "Liteni", "Salcea")
                .contains(trim(commune))) {
                return MOLDOVA_LINK;
            }

            if ("Bunești".equalsIgnoreCase(trim(commune))) {
                if (Arrays.asList("Uncești", "Petia").contains(trim(settlement))) {
                    return MOLDOVA_LINK;
                }
            }
            if ("Cârlibaba".equalsIgnoreCase(trim(commune))) {
                if (null == settlement) {
                    return "la limita între regiunile istorice "
                        + Stream.of(BUCOVINA_LINK, TRANSYLVANIA_LINK).collect(joining(" și "));
                }
                if (Arrays.asList("Șesuri", "Cârlibaba Nouă").contains(trim(settlement))) {
                    return TRANSYLVANIA_LINK;
                }
                return BUCOVINA_LINK;
            }
            if ("Cornu Luncii".equalsIgnoreCase(trim(commune))) {
                if (Arrays.asList("Dumbrava", "Păiseni", "Sasca Mare", "Sasca Mică", "Sasca Nouă", "Șinca")
                    .contains(trim(settlement))) {
                    return MOLDOVA_LINK;
                }
            }
            if ("Coșna".equalsIgnoreCase(trim(commune))) {
                if (Arrays.asList("Podu Coșnei", "Românești", "Valea Bancului").contains(trim(settlement))) {
                    return BUCOVINA_LINK;
                }
                if (null == settlement) {
                    return "la limita între regiunile istorice "
                        + Stream.of(BUCOVINA_LINK, TRANSYLVANIA_LINK).collect(joining(" și "));
                }
                return TRANSYLVANIA_LINK;
            }
            if ("Dorna-Arini".equalsIgnoreCase(trim(commune))) {
                if (!"Gheorghițeni".equalsIgnoreCase(trim(settlement))) {
                    return MOLDOVA_LINK;
                }
            }
            if ("Mitocu Dragomirnei".equalsIgnoreCase(trim(commune)) && "Mitocași".equalsIgnoreCase(trim(settlement))) {
                return MOLDOVA_LINK;
            }
            if ("Poiana Stampei".equalsIgnoreCase(trim(commune)) && "Dornișoara".equalsIgnoreCase(trim(settlement))) {
                return TRANSYLVANIA_LINK;
            }
            if ("Șaru Dornei".equalsIgnoreCase(trim(commune)) && !"Șaru Bucovinei".equalsIgnoreCase(trim(settlement))) {
                return MOLDOVA_LINK;
            }
            if ("Udești".equalsIgnoreCase(trim(commune)) && Arrays.asList("Racova", "Știrbăț").contains(trim(settlement))) {
                return MOLDOVA_LINK;
            }
            if ("Siret".equalsIgnoreCase(trim(commune)) && "Pădureni".equalsIgnoreCase(trim(settlement))) {
                return MOLDOVA_LINK;
            }

            return BUCOVINA_LINK;
        }
        return null;
    }

    private static int countIntroTemplates(String text) {
        int count = 0;
        Matcher m = INTRO_TEMPLATE_PATTERN.matcher(defaultString(text));
        while (m.find()) {
            count++;
        }
        return count;
    }

    private static String removeIntroTemplate(String text) {
        Matcher m = INTRO_TEMPLATE_PATTERN.matcher(text);
        if (!m.find()) {
            return text;
        }
        return trim(m.replaceAll("").replaceAll(" {2,}", " "));
    }

    private static void initLogging() {
        LoggerContext logbackContext = (LoggerContext) LoggerFactory.getILoggerFactory();

        PatternLayoutEncoder ple = new PatternLayoutEncoder();

        ple.setPattern("%date %level %logger{10} [%file:%line] %msg%n");
        ple.setContext(logbackContext);
        ple.start();

        ConsoleAppender<ILoggingEvent> appender = new ConsoleAppender<>();
        appender.setContext(logbackContext);
        appender.setName("console");
        appender.setEncoder(ple);
        appender.start();

        Logger roWikiLog = logbackContext.getLogger("org.wikipedia.ro");
        roWikiLog.setAdditive(false);
        roWikiLog.setLevel(Level.INFO);
        roWikiLog.addAppender(appender);

        Logger wikiLog = logbackContext.getLogger("wiki");
        wikiLog.setAdditive(false);
        wikiLog.setLevel(Level.WARN);
        wikiLog.addAppender(appender);

        Logger mongoLog = logbackContext.getLogger("org.mongodb");
        mongoLog.setAdditive(false);
        mongoLog.setLevel(Level.WARN);
        mongoLog.addAppender(appender);

        LevelChangePropagator levelChangePropagator = new LevelChangePropagator();
        levelChangePropagator.setResetJUL(true);
        logbackContext.addListener(levelChangePropagator);

        SLF4JBridgeHandler.removeHandlersForRootLogger();
        SLF4JBridgeHandler.install();
    }

    private static class DemoEntryComparator implements Comparator<Entry<String, Integer>> {

        @Override
        public int compare(Entry<String, Integer> arg0, Entry<String, Integer> arg1) {
            if (arg0.getKey().equals("necunoscută") && arg1.getKey().equals("altele")) {
                return 1;
            }
            if (arg1.getKey().equals("necunoscută") && arg0.getKey().equals("altele")) {
                return -1;
            }
            if (arg0.getKey().equals("altele")) {
                return 1;
            }
            if (arg0.getKey().equals("necunoscută")) {
                return 1;
            }
            return arg1.getValue() - arg0.getValue();
        }
    }

    private static class ReffedSentence {
        private String text;
        private String ref;

        public String getRef() {
            return ref;
        }

        public ReffedSentence setRef(String ref) {
            this.ref = ref;
            return this;
        }

        public String getText() {
            return text;
        }

        public ReffedSentence setText(String text) {
            this.text = text;
            return this;
        }

        public ReffedSentence(String text, String ref) {
            super();
            this.text = text;
            this.ref = ref;
        }

        public ReffedSentence(String text) {
            super();
            this.text = text;
        }
    }
}
