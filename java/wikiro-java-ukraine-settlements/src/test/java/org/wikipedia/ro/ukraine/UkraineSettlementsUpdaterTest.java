package org.wikipedia.ro.ukraine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.wikibase.Wikibase;
import org.wikibase.data.Claim;
import org.wikibase.data.Entity;
import org.wikibase.data.Item;
import org.wikibase.data.LanguageString;
import org.wikibase.data.Property;
import org.wikibase.data.Rank;
import org.wikibase.data.Sitelink;
import org.wikibase.data.Time;
import org.wikipedia.Wiki;
import org.wikipedia.ro.translit.IcuTransliterationService;

class UkraineSettlementsUpdaterTest {

    @Test
    void pureUnitTestsDoNotCallWikipediaOrWikidata() {
        Wiki wiki = mock(Wiki.class);
        Wikibase wikidata = mock(Wikibase.class);
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(wiki, wikidata);

        UkraineSettlementsUpdater.joinWithAnd(List.of("A", "B"));
        UkraineSettlementsUpdater.extractHromadaProperName("hromada rurală A");
        UkraineSettlementsUpdater.wikilinkTarget("[[A]]");

        verifyNoInteractions(wiki, wikidata);
    }

    @Test
    void dryRunDoesNotMoveRaionArticles() throws Exception {
        Wiki wiki = mock(Wiki.class);
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(wiki, mock(Wikibase.class));
        System.clearProperty("ukraine.updater.applyChanges");

        updater.applyArticleMove("Raionul Test, Regiune",
                "Raionul Test (pre-2020), Regiune", "test");

        verify(wiki, never()).move(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void joinsListsWithRomanianConjunction() {
        assertEquals("", UkraineSettlementsUpdater.joinWithAnd(List.of()));
        assertEquals("A", UkraineSettlementsUpdater.joinWithAnd(List.of("A")));
        assertEquals("A și B", UkraineSettlementsUpdater.joinWithAnd(List.of("A", "B")));
        assertEquals("A, B și C", UkraineSettlementsUpdater.joinWithAnd(List.of("A", "B", "C")));
    }

    @Test
    void stripsHromadaClassificationPrefixFromRomanianLabels() {
        assertEquals("Lîp'eanka", UkraineSettlementsUpdater.extractHromadaProperName(
                "Hromada rurală Lîp'eanka"));
        assertEquals("Cernăuți", UkraineSettlementsUpdater.extractHromadaProperName(
                "comunitatea teritorială Cernăuți"));
        assertEquals("Șpola", UkraineSettlementsUpdater.extractHromadaProperName(
                "hromada teritorială urbană Șpola"));
        assertEquals("Nume simplu", UkraineSettlementsUpdater.extractHromadaProperName("Nume simplu"));
        assertEquals("Ruska Poleana", UkraineSettlementsUpdater.extractHromadaProperName(
                "Ruska Poleana"));
        assertEquals("Ruska Poleana", UkraineSettlementsUpdater.extractHromadaProperName(
                "comunitatea teritorială Ruska Poleana"));
    }

    @Test
    void usesRomanianCollationForDiacritics() {
        List<String> names = List.of("Ștefan", "Zorilor", "Așezare", "Âncă", "Împărat", "Alba");
        List<String> sorted = names.stream()
                .sorted(UkraineSettlementsUpdater.createRomanianCollator())
                .toList();
        assertEquals(List.of("Âncă", "Alba", "Așezare", "Împărat", "Ștefan", "Zorilor"), sorted);
    }

    @Test
    void recognizesLinkedAdministrativeTypesInLeadParagraph() {
        String intro = """
                {{Infocaseta Așezare}}

                '''Monastîrîșce''' (în {{uk|Монастирищенський район}}) este un [[Raioanele Ucrainei|raion]] în [[regiunea Cerkasî]], [[Ucraina]]. Reședința sa este [[Monastîrîșce]].

                == Istorie ==
                """;

        UkraineSettlementsUpdater.LeadParagraph paragraph =
                UkraineSettlementsUpdater.findLeadParagraph(intro, "un raion");
        assertNotNull(paragraph);
        assertTrue(paragraph.text().contains("[[Raioanele Ucrainei|raion]]"));

        UkraineSettlementsUpdater.HistoricalName historical =
                UkraineSettlementsUpdater.parseHistoricalName(paragraph.text(), "un raion");
        assertNotNull(historical);
        assertEquals("'''Monastîrîșce'''", historical.name());
        assertEquals(" în [[regiunea Cerkasî]], [[Ucraina]]", historical.remainder());
        assertTrue(historical.trailingText().contains("Reședința sa este"));
    }

    @Test
    void recognizesOldRaionIntroWithIndependentCapital() {
        String intro = """
                {{Infocaseta Așezare}}

                '''Kaniv''' (în {{uk|Канівський район|Kanivskîi raion}}) este un [[Raioanele Ucrainei|raion]] în [[Regiunea Cerkasî|regiunea Cerkasî]], [[Ucraina]]. Reședința sa este orașul regional [[Kaniv|Kaniv]], care nu aparține raionului.
                """;

        UkraineSettlementsUpdater.LeadParagraph paragraph =
                UkraineSettlementsUpdater.findLeadParagraph(intro, "un raion");
        UkraineSettlementsUpdater.HistoricalName historical =
                UkraineSettlementsUpdater.parseHistoricalName(paragraph.text(), "un raion");

        String trailing = historical.trailingText()
                .replace("Reședința sa este", "Reședința sa era")
                .replace("care nu aparține raionului", "care nu aparținea raionului");
        assertTrue(trailing.contains("Reședința sa era orașul regional"));
        assertTrue(trailing.contains("care nu aparținea raionului"));
    }

    @Test
    void extractsUkrainianInfoboxHromadaWithoutLeadingSpace() {
        String text = "{{Село України\n"
                + " | назва = Бобриця\n"
                + " | район = [[Черкаський район]]\n"
                + " |громада=[[Бобрицька сільська громада]]}}";

        assertEquals("Бобрицька сільська громада",
                UkraineSettlementsUpdater.extractUkrainianInfoboxHromada(text));
    }

    @Test
    void parsesHromadaFromNestedSettlementInfobox() {
        String text = """
                {{Селище України|
                | назва = Верхнячка
                | населення = {{Formatnum:3447}}
                |голова=Наконечний Микола Миколайович
                |зображення=Верхнячка.jpg|громада=[[Христинівська міська громада]]}}
                """;

        assertEquals("Христинівська міська громада",
                UkraineSettlementsUpdater.extractUkrainianInfoboxHromada(text));
    }

    @Test
    void onlyParsesHromadaTemplatesBeforeArticleLead() {
        String text = """
        {{Селище України
        | назва=Верхнячка
        | громада=[[Христинівська міська громада]]
        }}
        '''Верхнячка'''&nbsp;— селище.

        {{Неінфобокс
        | громада=[[Неправильна громада]]
        }}
        """;

        assertEquals("Христинівська міська громада",
        UkraineSettlementsUpdater.extractUkrainianInfoboxHromada(text));
    }

    @Test
    void parsesInfoboxAfterParameterlessTemplate() {
        String text = """
        {{Otheruses}}
        {{НП України
        | назва = Чигирин
        | населення = {{Formatnum:8539}}
        |громада=[[Чигиринська міська громада]]|етнікон=чигиринець
        }}
        '''Чигири́н'''&nbsp;— місто.
        """;

        assertEquals("Чигиринська міська громада",
        UkraineSettlementsUpdater.extractUkrainianInfoboxHromada(text));
    }

    @Test
    void findsHromadaFromUkrainianArticle() throws Exception {
        Wiki ukWiki = mock(Wiki.class);
        Wikibase wikidata = mock(Wikibase.class);
        TestableUpdater updater = updaterWithUkwiki(ukWiki, wikidata);
        Entity settlement = settlementWithUkwiki("Бобриця (село)");
        Entity hromada = new Entity("Q1");

        when(ukWiki.getPageText(List.of("Бобриця (село)"))).thenReturn(List.of("""
        {{Село України
        | назва=Бобриця
        |громада=[[Бобрицька сільська громада]]}}
        '''Бобриця'''&nbsp;— село.
        """));
        when(ukWiki.resolveRedirects(List.of("Бобрицька сільська громада")))
        .thenReturn(List.of("Бобрицька сільська громада"));
        when(wikidata.getWikibaseItemBySiteAndTitle(
        "ukwiki", "Бобрицька сільська громада")).thenReturn(hromada);

        assertEquals(hromada, updater.findHromadaFromUkWiki(settlement));
    }

    @Test
    void findsHromadaFromResolvedRedirect() throws Exception {
        Wiki ukWiki = mock(Wiki.class);
        Wikibase wikidata = mock(Wikibase.class);
        TestableUpdater updater = updaterWithUkwiki(ukWiki, wikidata);
        Entity settlement = settlementWithUkwiki("Поселення");
        Entity hromada = new Entity("Q2");

        when(ukWiki.getPageText(List.of("Поселення"))).thenReturn(List.of(
        "{{НП України\n|громада=[[Стара назва]]}}\n"
        + "'''Поселення'''&nbsp;— село."));
        when(ukWiki.resolveRedirects(List.of("Стара назва")))
        .thenReturn(List.of("Нова назва"));
        when(wikidata.getWikibaseItemBySiteAndTitle(
        "ukwiki", "Нова назва")).thenReturn(hromada);

        assertEquals(hromada, updater.findHromadaFromUkWiki(settlement));
    }

    @Test
    void returnsNullWhenUkrainianArticleHasNoHromadaParameter() throws Exception {
        Wiki ukWiki = mock(Wiki.class);
        Wikibase wikidata = mock(Wikibase.class);
        TestableUpdater updater = updaterWithUkwiki(ukWiki, wikidata);
        Entity settlement = settlementWithUkwiki("Поселення");

        when(ukWiki.getPageText(List.of("Поселення"))).thenReturn(List.of(
        "{{НП України\n|назва=Поселення}}\n'''Поселення'''&nbsp;— село."));

        assertEquals(null, updater.findHromadaFromUkWiki(settlement));
        verifyNoInteractions(wikidata);
    }

    @Test
    void returnsNullWithoutUkrainianSitelink() throws Exception {
        Wiki ukWiki = mock(Wiki.class);
        TestableUpdater updater = updaterWithUkwiki(ukWiki, mock(Wikibase.class));

        assertEquals(null, updater.findHromadaFromUkWiki(new Entity("Q1")));
        verifyNoInteractions(ukWiki);
    }

    private static TestableUpdater updaterWithUkwiki(Wiki ukWiki, Wikibase wikidata) {
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(mock(Wiki.class), wikidata);
        updater.setUkwiki(ukWiki);
        return updater;
    }

    private static Entity settlementWithUkwiki(String title) {
        Entity entity = new Entity("Q10");
        entity.addSitelink(new Sitelink("ukwiki", title));
        return entity;
    }

    @Test
    void replacesOnlyInitialAdministrativeSentence() {
        String article = """
                {{Infocaseta Așezare
                |nume=X
                }}

                '''X''' (în {{uk|Ікс}}) este sat în [[Ucraina]]. Această informație istorică rămâne.

                == Demografie ==
                Text
                """;
        String result = UkraineSettlementsUpdater.replaceInitialAdministrativePhrase(
                article, "'''X''' ({{în limbi locale}}) este un sat din [[Ucraina]].");

        assertTrue(result.contains(
                "'''X''' ({{în limbi locale}}) este un sat din [[Ucraina]]. "
                + "Această informație istorică rămâne."));
        assertTrue(result.contains("== Demografie ==\nText"));
        assertFalse(result.contains("'''X''' (în {{uk|Ікс}})"));
        assertTrue(result.contains("Această informație istorică rămâne."));
    }

    @Test
    void movesIntroductionTemplateAfterFirstParagraphAndBeforeNextSection() {
        String article = """
                {{Infocaseta Așezare}}

                '''X''' este un sat.

                Al doilea paragraf.

                == Demografie ==
                Text

                {{Introducere așezare}}
                """;
        String result = UkraineSettlementsUpdater.insertIntroductionTemplateAfterFirstParagraph(
                article, article.indexOf("'''"));

        int template = result.indexOf("{{Introducere așezare}}");
        assertTrue(template > result.indexOf("'''X''' este un sat."));
        assertTrue(template < result.indexOf("== Demografie =="));
        assertEquals(1, result.split(Pattern.quote("{{Introducere așezare}}"), -1).length - 1);
    }

    @Test
    void normalizesLeadOfExistingGeneratedArticle() {
        String existing = "Text înainte\n\n"
                + "'''Veche''' este veche.\n\n"
                + "Conținut păstrat.\n\n{{Introducere așezare}}\n\n== Istorie ==";
        String generated = "{{Infocaseta Așezare}}\n"
                + "'''Nou''' (în {{langx|uk|Новий|auto-transl=yes}}) este nou.\n"
                + "{{Introducere așezare}}\n\nGenerated remainder";

        String normalized = UkraineSettlementsUpdater.normalizeExistingArticleLead(
                existing, generated);

        assertTrue(normalized.startsWith("{{Infocaseta Așezare}}"));
        assertTrue(normalized.contains(
                "'''Nou''' (în {{langx|uk|Новий|auto-transl=yes}}) este nou.\n"
                + "{{Introducere așezare}}"));
        assertTrue(normalized.contains("Conținut păstrat."));
        assertTrue(normalized.contains("== Istorie =="));
        assertFalse(normalized.contains("Generated remainder"));
        assertEquals(1,
                normalized.split(Pattern.quote("{{Introducere așezare}}"), -1).length - 1);
    }

    @Test
    void keepsHistorySentenceWhenNormalizingNewRaionArticle() {
        String existing = "{{Infocaseta Așezare\n|tip=Raion\n}}\n\n"
                + "'''Raion nou''' este un raion.\n"
                + "{{Introducere așezare}}\n\n== Note ==";
        String generated = "{{Infocaseta Așezare}}\n"
                + "'''Raion nou''' este un raion.\n"
                + "A fost înființat în 2020 pe teritoriile fostului raion [[Veche]].\n"
                + "{{Introducere așezare}}\n\n== Note ==";

        String normalized = UkraineSettlementsUpdater.normalizeExistingArticleLead(
                existing, generated);

        assertTrue(normalized.contains(
                "'''Raion nou''' este un raion.\n"
                + "A fost înființat în 2020 pe teritoriile fostului raion [[Veche]].\n"
                + "{{Introducere așezare}}"));
    }

    @Test
    void preservesExistingParameterizedInfoboxWhenNormalizingLead() {
        String existing = "{{Infocaseta Așezare\n|tip=Raion\n}}\n\n"
                + "'''Veche''' este veche.\n\n== Note ==";
        String generated = "{{Infocaseta Așezare}}\n"
                + "'''Nou''' este nou.\n{{Introducere așezare}}";

        String normalized = UkraineSettlementsUpdater.normalizeExistingArticleLead(
                existing, generated);

        assertTrue(normalized.startsWith("{{Infocaseta Așezare\n|tip=Raion\n}}"));
        assertEquals(1, normalized.split(Pattern.quote("{{Infocaseta Așezare"), -1).length - 1);
    }

    @Test
    void extractsWikilinkTargets() {
        assertEquals("Comuna X, Y",
                UkraineSettlementsUpdater.wikilinkTarget("[[Comuna X, Y]]"));
        assertEquals("Comuna X, Y",
                UkraineSettlementsUpdater.wikilinkTarget("[[Comuna X, Y|comuna X]]"));
        assertEquals(null, UkraineSettlementsUpdater.wikilinkTarget("plain text"));
    }

    @Test
    void computesUnifiedDiffWithLimitedContext() {
        String before = "line0\nline1\nline2\nline3\nold phrase\nline5\nline6\nline7\nline8\nline9";
        String after = "line0\nline1\nline2\nline3\nnew phrase\nline5\nline6\nline7\nline8\nline9";

        String diff = UkraineSettlementsUpdater.unifiedDiff("Page", before, after);

        assertTrue(diff.startsWith("--- Page\n+++ Page\n@@"));
        assertTrue(diff.contains("-old phrase"));
        assertTrue(diff.contains("+new phrase"));
        assertFalse(diff.contains(" line0"));
        assertFalse(diff.contains(" line9"));
    }

    @Test
    void identifiesFormerDistrictClaims() {
        Entity district = new Entity("Q1");
        Property instanceOf = new Property("P31");
        district.addClaim(instanceOf, new Claim(
                instanceOf, new Item(new Entity("Q114072597"))));
        assertTrue(UkraineSettlementsUpdater.isFormerDistrict(district));

        Entity modernDistrict = new Entity("Q2");
        modernDistrict.addClaim(instanceOf, new Claim(
                instanceOf, new Item(new Entity("Q123"))));
        assertFalse(UkraineSettlementsUpdater.isFormerDistrict(modernDistrict));

        Entity numericFormerDistrict = new Entity("Q3");
        numericFormerDistrict.addClaim(instanceOf, new Claim(
                instanceOf, new Item(new Entity("114072597"))));
        assertTrue(UkraineSettlementsUpdater.isFormerDistrict(numericFormerDistrict));
    }

    @Test
    void resolvesCurrentOfficialUkrainianRaionNameAsFallback() {
        Entity raion = new Entity("Q2996148");
        Property officialName = new Property("P1448");
        Claim current = new Claim(officialName,
                new LanguageString("uk", "Переяслав-Хмельницький район"));
        current.setId("current");
        current.setRank(Rank.NORMAL);
        raion.addClaim(officialName, current);
        Claim historical = new Claim(officialName,
                new LanguageString("uk", "Переяславський район"));
        historical.setId("historical");
        historical.setRank(Rank.NORMAL);
        historical.addQualifier(new Property("P582"), new Time(1944));
        raion.addClaim(officialName, historical);

        IcuTransliterationService transliteration = mock(IcuTransliterationService.class);
        when(transliteration.transliterate("Переяслав-Хмельницький", "uk"))
                .thenReturn("Pereiaslav-Hmelnițkîi");
        TestableUpdater updater = new TestableUpdater();
        updater.setTransliterationService(transliteration);

        assertEquals("Pereiaslav-Hmelnițkîi",
                updater.currentOfficialUkrainianRaionName(raion));
    }

    @Test
    void oldRaionPrefersRomanianLabel() {
        Entity raion = new Entity("Q2996148");
        raion.addLabel("ro", "Raionul Pereiaslav-Hmelnițki");
        raion.addLabel("uk", "Переяслав-Хмельницький район");
        Property instanceOf = new Property("P31");
        Claim oldRaion = new Claim(instanceOf, new Item(new Entity("Q114072597")));
        oldRaion.setId("old-raion");
        oldRaion.setRank(Rank.NORMAL);
        raion.addClaim(instanceOf, oldRaion);

        UkraineSettlementsUpdater updater = new UkraineSettlementsUpdater();

        assertEquals("Pereiaslav-Hmelnițki",
                updater.computeRaionName(raion, "Kiev"));
    }

    @Test
    void historicalRaionNameComesFromEntityNotRelatedArticleTitle() {
        Entity raion = new Entity("Q2996148");
        Property officialName = new Property("P1448");
        Claim current = new Claim(officialName,
                new LanguageString("uk", "Переяслав-Хмельницький район"));
        current.setId("current-name");
        current.setRank(Rank.NORMAL);
        raion.addClaim(officialName, current);
        Property instanceOf = new Property("P31");
        Claim formerRaion = new Claim(instanceOf, new Item(new Entity("Q114072597")));
        formerRaion.setId("former");
        formerRaion.setRank(Rank.NORMAL);
        raion.addClaim(instanceOf, formerRaion);

        IcuTransliterationService transliteration = mock(IcuTransliterationService.class);
        when(transliteration.transliterate("Переяслав-Хмельницький", "uk"))
                .thenReturn("Pereiaslav-Hmelnițkîi");
        TestableUpdater updater = new TestableUpdater();
        updater.setTransliterationService(transliteration);

        assertEquals("Pereiaslav-Hmelnițkîi",
                updater.resolveHistoricalRaionNameForTest(raion, "Kiev"));
    }

    @Test
    void excludesFormerDistrictsWhenFormattingRaionSuccessors() {
        Entity former = new Entity("Q2215622");
        Property instanceOf = new Property("P31");
        former.addClaim(instanceOf, new Claim(
                instanceOf, new Item(new Entity("Q114072597"))));
        Entity current = new Entity("Q103812172");

        String result = UkraineSettlementsUpdater.formatNewRaions(List.of(
                new UkraineSettlementsUpdater.RaionSuccessor(former, "Jașkiv"),
                new UkraineSettlementsUpdater.RaionSuccessor(current, "Uman")));

        assertEquals("{{Ill-wd|Q103812172|3=raionul Uman}}", result);
        assertFalse(result.contains("Q2215622"));
    }

    @Test
    void resolvesHromadaNameFromCapitalInsteadOfRaionParent() throws Exception {
        Entity hromada = new Entity("Q28546697");
        hromada.addLabel("uk", "Стеблівська селищна громада");
        hromada.addLabel("ro", "Zvenâhorodskâi raion");
        addItemClaim(hromada, "P36", "Q1026920");
        addItemClaim(hromada, "P131", "Q999999");

        Entity capital = new Entity("Q1026920");
        capital.addLabel("uk", "Стеблів");
        Entity raion = new Entity("Q999999");
        raion.addLabel("uk", "Звенигородський район");

        Wikibase wikidata = mock(Wikibase.class);
        when(wikidata.getWikibaseItemById(any(String.class))).thenAnswer(invocation -> {
            String requested = invocation.getArgument(0);
            return switch (requested) {
                case "Q1026920" -> capital;
                case "Q999999" -> raion;
                default -> null;
            };
        });
        IcuTransliterationService transliteration = mock(IcuTransliterationService.class);
        when(transliteration.transliterate("Стеблів", "uk")).thenReturn("Stebliv");
        when(transliteration.transliterate("Звенигородський район", "uk"))
                .thenReturn("Zvenyhorodskyi raion");

        TestableUpdater updater = new TestableUpdater();
        updater.setServices(mock(Wiki.class), wikidata);
        updater.setTransliterationService(transliteration);

        assertEquals("Stebliv", updater.resolveNewHromadaName(hromada, false));
    }

    @Test
    void usesRomanianSettlementNameForHromadaWhereRomanianNamesArePreferred() throws Exception {
        Entity capital = new Entity("Q20");
        capital.addLabel("uk", "Глибока");
        capital.addLabel("ro", "Adâncata");
        Entity namedAfterPerson = new Entity("Q30");
        namedAfterPerson.addLabel("uk", "Тарас Шевченко");
        namedAfterPerson.addLabel("ro", "Taras Șevcenko (poet)");
        Wikibase wikidata = mock(Wikibase.class);
        when(wikidata.getWikibaseItemById(any(String.class))).thenAnswer(invocation ->
                switch ((String) invocation.getArgument(0)) {
                    case "Q20" -> capital;
                    case "Q30" -> namedAfterPerson;
                    default -> null;
                });
        IcuTransliterationService transliteration = mock(IcuTransliterationService.class);
        when(transliteration.transliterate("Глибока", "uk")).thenReturn("Hlîboka");
        when(transliteration.transliterate("Тарас Шевченко", "uk")).thenReturn("Taras Șevcenko");
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(mock(Wiki.class), wikidata);
        updater.setTransliterationService(transliteration);

        Entity unlabelled = new Entity("Q1");
        addItemClaim(unlabelled, "P36", "Q20");
        assertEquals("Adâncata", updater.resolveNewHromadaName(unlabelled, true));
        assertEquals("Hlîboka", updater.resolveNewHromadaName(unlabelled, false));

        Entity transliteratedLabel = new Entity("Q2");
        transliteratedLabel.addLabel("ro", "Hlîboka");
        addItemClaim(transliteratedLabel, "P36", "Q20");
        assertEquals("Adâncata", updater.resolveNewHromadaName(transliteratedLabel, true));

        Entity customLabel = new Entity("Q3");
        customLabel.addLabel("ro", "Altă denumire");
        addItemClaim(customLabel, "P36", "Q20");
        assertEquals("Altă denumire", updater.resolveNewHromadaName(customLabel, true));

        Entity namedAfterNonSettlement = new Entity("Q4");
        addItemClaim(namedAfterNonSettlement, "P138", "Q30");
        addItemClaim(namedAfterNonSettlement, "P36", "Q20");
        assertEquals("Taras Șevcenko",
                updater.resolveNewHromadaName(namedAfterNonSettlement, true));
    }

    @Test
    void prefersOfficialUkrainianNameForHromadaIntro() {
        Entity hromada = new Entity("Q1");
        hromada.addLabel("uk", "Fallback label");
        Property officialName = new Property("P1448");
        Claim claim = new Claim(officialName,
                new org.wikibase.data.LanguageString("uk", "Стеблівська селищна громада"));
        claim.setId("official-name");
        claim.setRank(Rank.PREFERRED);
        hromada.addClaim(officialName, claim);

        assertEquals("Стеблівська селищна громада",
                UkraineSettlementsUpdater.preferredUkrainianName(hromada));
    }

    @Test
    void classifiesSettlementsBySpecificTypeBeforeGenericHumanSettlement() {
        Entity village = new Entity("Q1");
        addItemClaim(village, "P31", "Q486972");
        addItemClaim(village, "P31", "Q21672098");
        assertEquals(UkraineSettlementsUpdater.SettlementType.VILLAGE,
                UkraineSettlementsUpdater.classifySettlement(village));

        Entity regionalCity = new Entity("Q2");
        addItemClaim(regionalCity, "P31", "Q486972");
        addItemClaim(regionalCity, "P31", "Q5123999");
        assertEquals(UkraineSettlementsUpdater.SettlementType.REGIONAL_CITY,
                UkraineSettlementsUpdater.classifySettlement(regionalCity));

        Entity urbanSettlement = new Entity("Q3");
        addItemClaim(urbanSettlement, "P31", "Q4100864");
        assertEquals(UkraineSettlementsUpdater.SettlementType.URBAN_SETTLEMENT,
                UkraineSettlementsUpdater.classifySettlement(urbanSettlement));
    }

    @Test
    void normalizesNumericWikibaseIdsForSettlementTypes() {
        Entity village = new Entity("Q1");
        addItemClaim(village, "P31", "21672098");
        assertEquals(UkraineSettlementsUpdater.SettlementType.VILLAGE,
                UkraineSettlementsUpdater.classifySettlement(village));
        assertEquals("Q21672098", UkraineSettlementsUpdater.normalizeQid("21672098"));
        Entity raion = new Entity("Q2");
        addItemClaim(raion, "P31", "1267632");
        assertTrue(UkraineSettlementsUpdater.hasInstanceOf(raion, "Q1267632"));
    }

    @Test
    void ignoresExpiredSettlementTypeWhenClassifying() {
        Entity settlement = new Entity("Q1");
        Property instanceOf = new Property("P31");
        Claim expiredCity = new Claim(instanceOf, new Item(new Entity("Q5123999")));
        expiredCity.setId("expired-city");
        expiredCity.setRank(Rank.NORMAL);
        expiredCity.addQualifier(new Property("P582"), new Time(2020));
        settlement.addClaim(instanceOf, expiredCity);
        addItemClaim(settlement, "P31", "Q486972");

        assertEquals(UkraineSettlementsUpdater.SettlementType.HAMLET,
                UkraineSettlementsUpdater.classifySettlement(settlement));
    }

    @Test
    void romanianLabelIsOnlyProposedInDryRun() throws Exception {
        Wikibase wikidata = mock(Wikibase.class);
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(mock(Wiki.class), wikidata);
        java.io.StringWriter report = new java.io.StringWriter();
        updater.setWikidataLabelsReport(new java.io.PrintWriter(report, true));
        Entity entity = new Entity("Q1");
        entity.addLabel("ro", "Velîkîi Hutir");
        System.clearProperty("ukraine.updater.applyChanges");

        updater.updateRomanianLabel(entity, "Velâkâi Hutir");

        verifyNoInteractions(wikidata);
        assertEquals("PROPOSED Q1: Velîkîi Hutir --> Velâkâi Hutir", report.toString().trim());
    }

    @Test
    void romanianLabelUpdateKeepsOldLabelAsAlias() throws Exception {
        Wikibase wikidata = mock(Wikibase.class);
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(mock(Wiki.class), wikidata);
        updater.setWikidataLabelsReport(new java.io.PrintWriter(java.io.Writer.nullWriter()));
        updater.markWikidataLoggedIn();
        Entity entity = new Entity("Q1");
        entity.addLabel("ro", "Velîkîi Hutir");
        System.setProperty("ukraine.updater.applyChanges", "true");
        try {
            updater.updateRomanianLabel(entity, "Velâkâi Hutir");
            updater.updateRomanianLabel(entity, "Velîkîi Hutir");
        } finally {
            System.clearProperty("ukraine.updater.applyChanges");
        }

        Entity unlabelled = new Entity("Q2");
        System.setProperty("ukraine.updater.applyChanges", "true");
        try {
            updater.updateRomanianLabel(unlabelled, "Zdobutok");
        } finally {
            System.clearProperty("ukraine.updater.applyChanges");
        }
        verify(wikidata).setLabel("Q2", "ro", "Zdobutok");
        verify(wikidata, never()).addAliases(
                org.mockito.ArgumentMatchers.eq("Q2"), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any());

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(wikidata);
        order.verify(wikidata).addAliases("Q1", "ro", List.of("Velîkîi Hutir"));
        order.verify(wikidata).setLabel("Q1", "ro", "Velâkâi Hutir");
        verifyNoOtherWikidataWrites(wikidata);
    }

    @Test
    void oldCommuneLabelFallsBackToTransliteratedUkrainianLabel() {
        Entity commune = new Entity("Q21681352");
        commune.addLabel("uk", "Драбове-Барятинська сільська рада");
        Entity village = new Entity("Q1");
        village.addLabel("uk", "Драбове");
        assertTrue(UkraineSettlementsUpdater.isOldCommuneItem(commune));
        assertFalse(UkraineSettlementsUpdater.isOldCommuneItem(village));

        IcuTransliterationService transliteration = mock(IcuTransliterationService.class);
        when(transliteration.transliterate("Драбове-Барятинська", "uk"))
                .thenReturn("Drabove-Bareatânska");
        TestableUpdater updater = new TestableUpdater();
        updater.setTransliterationService(transliteration);
        assertEquals("Drabove-Bareatânska", updater.resolveOldCommuneLabel(commune));
    }

    @Test
    void movesSingleVillageCommuneArticleToVillageItem() throws Exception {
        Wiki wiki = mock(Wiki.class);
        when(wiki.getPageText(List.of("Apoleanka, Babanka"))).thenReturn(List.of(
                "'''Apoleanka''' este o comună în [[Raionul Babanka, Cerkasî|raionul Babanka]],"
                        + " [[regiunea Cerkasî]], [[Ucraina]], formată numai din satul de reședință."));
        Wikibase wikidata = mock(Wikibase.class);
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(wiki, wikidata);
        updater.setWikidataLabelsReport(new java.io.PrintWriter(java.io.Writer.nullWriter()));
        updater.markWikidataLoggedIn();
        Entity commune = new Entity("Q10");
        commune.addLabel("ro", "Apoleanska silska rada");
        commune.addDescription("ro", "comună în Ucraina");
        Entity village = new Entity("Q20");
        System.setProperty("ukraine.updater.applyChanges", "true");
        try {
            updater.relinkSingleVillageCommune("Apoleanka, Babanka", commune, village,
                    "Apoleanka", "Cerkasî");
        } finally {
            System.clearProperty("ukraine.updater.applyChanges");
        }

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(wikidata);
        order.verify(wikidata).setSitelink("Q10", "rowiki", "");
        order.verify(wikidata).setSitelink("Q20", "rowiki", "Apoleanka, Babanka");
        order.verify(wikidata).setDescription("Q10", "ro",
                "fostă comună în raionul Babanka, regiunea Cerkasî, Ucraina");
        order.verify(wikidata).setLabel("Q10", "ro", "Apoleanka");
        org.mockito.Mockito.verify(wikidata).addAliases("Q10", "ro", List.of("Apoleanska silska rada"));
        verifyNoOtherWikidataWrites(wikidata);
    }

    @Test
    void linksCreatedArticleToItemOnlyWhenApplyingChanges() throws Exception {
        Wikibase wikidata = mock(Wikibase.class);
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(mock(Wiki.class), wikidata);
        updater.markWikidataLoggedIn();
        java.io.StringWriter report = new java.io.StringWriter();
        java.io.PrintWriter reportWriter = new java.io.PrintWriter(report, true);
        Entity hromada = new Entity("Q30");
        String title = "Comunitatea teritorială Babanka, Uman";

        updater.linkRowikiArticle(hromada, title, reportWriter);
        verifyNoOtherWikidataWrites(wikidata);
        System.setProperty("ukraine.updater.applyChanges", "true");
        try {
            updater.linkRowikiArticle(hromada, title, reportWriter);
        } finally {
            System.clearProperty("ukraine.updater.applyChanges");
        }

        verify(wikidata).setSitelink("Q30", "rowiki", title);
        verifyNoOtherWikidataWrites(wikidata);
        assertEquals(title, hromada.getSitelinks().get("rowiki").getPageName());
        assertTrue(report.toString().contains("PROPOSED LINK Q30 -> " + title));
        assertTrue(report.toString().contains("LINKED Q30 -> " + title));
    }

    @Test
    void romanianDescriptionIsOnlyWrittenWhenDifferent() throws Exception {
        Wikibase wikidata = mock(Wikibase.class);
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(mock(Wiki.class), wikidata);
        updater.setWikidataLabelsReport(new java.io.PrintWriter(java.io.Writer.nullWriter()));
        updater.markWikidataLoggedIn();
        String description = "comunitate teritorială în raionul Uman, regiunea Cerkasî, Ucraina";
        Entity unchanged = new Entity("Q1");
        unchanged.addDescription("ro", description);
        Entity changed = new Entity("Q2");
        changed.addDescription("ro", "hromadă din Ucraina");
        System.setProperty("ukraine.updater.applyChanges", "true");
        try {
            updater.updateRomanianDescription(unchanged, description);
            updater.updateRomanianDescription(changed, description);
        } finally {
            System.clearProperty("ukraine.updater.applyChanges");
        }
        verify(wikidata).setDescription("Q2", "ro", description);
        verifyNoOtherWikidataWrites(wikidata);
    }

    @Test
    void settlementDescriptionAddsHromadaOnCollision() throws Exception {
        String base = UkraineSettlementsUpdater.settlementDescription("un sat", null, "Uman",
                "Cerkasî");
        String withHromada = UkraineSettlementsUpdater.settlementDescription("un sat",
                "comunitatea teritorială rurală Babanka", "Uman", "Cerkasî");
        assertEquals("sat în raionul Uman, regiunea Cerkasî, Ucraina", base);
        assertEquals("sat în comunitatea teritorială rurală Babanka, raionul Uman, regiunea Cerkasî,"
                + " Ucraina", withHromada);

        Wikibase wikidata = mock(Wikibase.class);
        // wiki-java reports API errors as UnknownError carrying the raw response
        UnknownError collision = new UnknownError("MW API error. Server response was: <?xml version=\"1.0\"?>"
                + "<api><error code=\"modification-failed\" info=\"Item [[Q9|Q9]] already has label"
                + " &quot;Apoleanka&quot; associated with language code ro, using the same description"
                + " text.\"><messages><message name=\"wikibase-validator-label-with-description-conflict\">"
                + "</message></messages></error></api>");
        org.mockito.Mockito.doThrow(collision).when(wikidata).setDescription("Q1", "ro", base);
        org.mockito.Mockito.doThrow(collision).doNothing().when(wikidata)
                .setLabel("Q2", "ro", "Apoleanka");
        TestableUpdater updater = new TestableUpdater();
        updater.setServices(mock(Wiki.class), wikidata);
        updater.setWikidataLabelsReport(new java.io.PrintWriter(java.io.Writer.nullWriter()));
        updater.markWikidataLoggedIn();
        Entity collidingDescription = new Entity("Q1");
        collidingDescription.addLabel("ro", "Apoleanka");
        Entity collidingLabel = new Entity("Q2");
        collidingLabel.addLabel("ro", "Apolianka");
        collidingLabel.addDescription("ro", base);
        System.setProperty("ukraine.updater.applyChanges", "true");
        try {
            assertTrue(updater.updateRomanianDescription(collidingDescription, base, withHromada));
            assertTrue(updater.updateRomanianLabel(collidingLabel, "Apoleanka", withHromada));
        } finally {
            System.clearProperty("ukraine.updater.applyChanges");
        }
        verify(wikidata).setDescription("Q1", "ro", withHromada);
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(wikidata);
        order.verify(wikidata).setLabel("Q2", "ro", "Apoleanka");
        order.verify(wikidata).setDescription("Q2", "ro", withHromada);
        order.verify(wikidata).setLabel("Q2", "ro", "Apoleanka");
    }

    @Test
    void classifiesRuralSettlementsAsHamlets() {
        Entity rural = new Entity("Q1");
        addItemClaim(rural, "P31", "Q121366249");
        assertEquals(UkraineSettlementsUpdater.SettlementType.HAMLET,
                UkraineSettlementsUpdater.classifySettlement(rural));

        Entity village = new Entity("Q2");
        addItemClaim(village, "P31", "Q486972");
        addItemClaim(village, "P31", "Q532");
        assertEquals(UkraineSettlementsUpdater.SettlementType.VILLAGE,
                UkraineSettlementsUpdater.classifySettlement(village));
    }

    @Test
    void convertsVillageCategoriesToHamletCategories() {
        String text = "x\n[[Categorie:Sate din raionul Drabiv, Cerkasî|Așanivka]]\n"
                + "[[Categorie:Sate din regiunea Cerkasî|Așanivka]]\n[[Categorie:Localități]]";
        String converted = UkraineSettlementsUpdater.toHamletCategories(text);
        assertEquals("x\n[[Categorie:Așezări rurale din raionul Drabiv, Cerkasî|Așanivka]]\n"
                + "[[Categorie:Așezări rurale din regiunea Cerkasî|Așanivka]]\n[[Categorie:Localități]]",
                converted);
        assertEquals(java.util.List.of("Categorie:Așezări rurale din raionul Drabiv, Cerkasî",
                "Categorie:Așezări rurale din regiunea Cerkasî"),
                UkraineSettlementsUpdater.hamletCategories(converted));
    }

    @Test
    void describesHamletCategoryTree() {
        assertEquals("[[Categorie:Așezări rurale din regiunea Cerkasî după raion|Drabiv]]\n"
                + "[[Categorie:Așezări rurale din Ucraina după raion|Drabiv, Cerkasî]]\n"
                + "[[Categorie:Raionul Drabiv, Cerkasî| ]]",
                UkraineSettlementsUpdater.hamletCategoryText(
                        "Categorie:Așezări rurale din raionul Drabiv, Cerkasî"));
        assertEquals("[[Categorie:Așezări rurale din Ucraina după regiune|Cerkasî]]\n"
                + "[[Categorie:Regiunea Cerkasî| ]]",
                UkraineSettlementsUpdater.hamletCategoryText("Categorie:Așezări rurale din regiunea Cerkasî"));
        assertEquals("[[Categorie:Așezări rurale din regiunea Cerkasî| ]]",
                UkraineSettlementsUpdater.hamletCategoryText(
                        "Categorie:Așezări rurale din regiunea Cerkasî după raion"));
        assertEquals(null, UkraineSettlementsUpdater.hamletCategoryText("Categorie:Așezări rurale din România"));
    }

    @Test
    void summarizesLargeVillageGroupWithoutRepeatingLabel() {
        String composition = UkraineSettlementsUpdater.formatSettlementGroupSummary(
                UkraineSettlementsUpdater.SettlementType.VILLAGE,
                "satele", "7 sate", true);
        assertEquals("7 sate", composition);
        assertFalse(composition.contains("satele 7 sate"));

        assertEquals("satele A și B",
                UkraineSettlementsUpdater.formatSettlementGroupSummary(
                        UkraineSettlementsUpdater.SettlementType.VILLAGE,
                        "satele", "A și B", false));
    }

    @Test
    void buildsHistoricalRaionTitleBeforeNewArticleCreation() {
        assertEquals("Raionul Jașkiv (pre-2020), Cerkasî",
                UkraineSettlementsUpdater.historicalRaionTitle(
                        "Raionul Jașkiv, Cerkasî"));
        assertEquals("Raionul Test (pre-2020)",
                UkraineSettlementsUpdater.historicalRaionTitle("Raionul Test"));
        assertEquals("fostului raion",
                UkraineSettlementsUpdater.pluralizeRaionIntro(1));
        assertEquals("fostelor raioane",
                UkraineSettlementsUpdater.pluralizeRaionIntro(2));
        assertEquals("Jașkiv", UkraineSettlementsUpdater.historicalRaionNameFromTitle(
                "Raionul Jașkiv (pre-2020), Cerkasî"));
    }

    @Test
    void selectsUkrainianOfficialNameValidInReferenceYear() {
        Entity city = new Entity("Q158292");
        Property officialName = new Property("P1448");
        Property start = new Property("P580");
        Property end = new Property("P582");
        Claim current = new Claim(officialName, new LanguageString("uk", "Кропивницький"));
        current.setId("current");
        current.setRank(Rank.PREFERRED);
        current.addQualifier(start, new Time(2016));
        city.addClaim(officialName, current);
        Claim russian = new Claim(officialName, new LanguageString("ru", "Кировоград"));
        russian.setId("russian");
        russian.setRank(Rank.NORMAL);
        russian.addQualifier(start, new Time(1939));
        russian.addQualifier(end, new Time(2016));
        city.addClaim(officialName, russian);
        Claim deprecated = new Claim(officialName, new LanguageString("uk", "Кірово"));
        deprecated.setId("deprecated");
        deprecated.setRank(Rank.DEPRECATED);
        deprecated.addQualifier(start, new Time(2000));
        deprecated.addQualifier(end, new Time(2020));
        city.addClaim(officialName, deprecated);

        assertEquals(null, UkraineSettlementsUpdater.ukrainianOfficialNameAt(city, 2014));

        Claim in2014 = new Claim(officialName, new LanguageString("uk", "Кіровоград"));
        in2014.setId("in-2014");
        in2014.setRank(Rank.NORMAL);
        in2014.addQualifier(start, new Time(1939));
        in2014.addQualifier(end, new Time(2016));
        city.addClaim(officialName, in2014);

        assertEquals("Кіровоград", UkraineSettlementsUpdater.ukrainianOfficialNameAt(city, 2014));
    }

    @Test
    void acceptsUkrainianOfficialNameWithEndDateButNoStartDate() {
        Entity town = new Entity("Q2391367");
        Property officialName = new Property("P1448");
        Property start = new Property("P580");
        Property end = new Property("P582");
        Claim current = new Claim(officialName, new LanguageString("uk", "Калинопіль"));
        current.setId("current");
        current.setRank(Rank.PREFERRED);
        current.addQualifier(start, new Time(2024));
        town.addClaim(officialName, current);
        Claim endedBefore = new Claim(officialName, new LanguageString("uk", "Калниболота"));
        endedBefore.setId("ended-before");
        endedBefore.setRank(Rank.NORMAL);
        endedBefore.addQualifier(end, new Time(1793));
        town.addClaim(officialName, endedBefore);

        assertEquals(null, UkraineSettlementsUpdater.ukrainianOfficialNameAt(town, 2014));

        Claim former = new Claim(officialName, new LanguageString("uk", "Катеринопіль"));
        former.setId("former");
        former.setRank(Rank.NORMAL);
        former.addQualifier(end, new Time(2024));
        town.addClaim(officialName, former);

        assertEquals("Катеринопіль", UkraineSettlementsUpdater.ukrainianOfficialNameAt(town, 2014));
    }

    @Test
    void comparesNameStemsAcrossTransliterationRules() {
        assertTrue(UkraineSettlementsUpdater.haveSameNameStem("Bîrlivka", "Bârlivka"));
        assertTrue(UkraineSettlementsUpdater.haveSameNameStem("Ciîhîrîn", "Ciâhârân"));
        assertFalse(UkraineSettlementsUpdater.haveSameNameStem("Bohacivka", "Bahacivka"));
    }

    @Test
    void listsPossibleExistingTitlesOfMissingSettlement() {
        List<String> titles = UkraineSettlementsUpdater.possibleExistingTitles(
                "Kâslivka", "Zvenâhorodka", "Horodâșce", "Raionul Horodîșce (pre-2020), Cerkasî");

        assertTrue(titles.contains("Kâslivka"));
        assertTrue(titles.contains("Kîslivka"));
        assertTrue(titles.contains("Kâslivka, Zvenâhorodka"));
        assertTrue(titles.contains("Kîslivka, Zvenîhorodka"));
        assertTrue(titles.contains("Kîslivka, Horodîșce"));
        assertTrue(titles.contains("Kâslivka, Horodâșce"));
        assertEquals(titles.size(), new java.util.HashSet<>(titles).size());
    }

    @Test
    void renamesOldRaionAndOldCommuneTitles() {
        assertEquals("Raionul Monastârâșce, Cerkasî",
                UkraineSettlementsUpdater.renameOldRaionTitle(
                        "Raionul Monastîrîșce, Cerkasî", "Monastârâșce"));
        assertEquals("Raionul Zvenâhorodka (pre-2020), Cerkasî",
                UkraineSettlementsUpdater.renameOldRaionTitle(
                        "Raionul Zvenîhorodka (pre-2020), Cerkasî", "Zvenâhorodka"));

        assertEquals("Comuna Kobrânova Hreblea, Talne",
                UkraineSettlementsUpdater.renameOldCommuneTitle(
                        "Comuna Kobrînova Hreblea, Talne", "Kobrânova Hreblea", "Talne", "Talne"));
        assertEquals("Comuna Antonivka, Monastârâșce",
                UkraineSettlementsUpdater.renameOldCommuneTitle(
                        "Comuna Antonivka, Monastîrîșce", null, "Monastîrîșce", "Monastârâșce"));
        assertEquals("Comuna Stepankî, raionul Cerkasî, regiunea Cerkasî",
                UkraineSettlementsUpdater.renameOldCommuneTitle(
                        "Comuna Stepankî, raionul Cerkasî, regiunea Cerkasî",
                        "Stepankî", "Cerkasî", "Cerkasî"));
        assertEquals("Comuna Bârlivka",
                UkraineSettlementsUpdater.renameOldCommuneTitle(
                        "Comuna Bîrlivka", "Bârlivka", null, null));
        assertEquals("Kobrînova Hreblea",
                UkraineSettlementsUpdater.oldCommuneNameFromTitle("Comuna Kobrînova Hreblea, Talne"));
    }

    @Test
    void replacesOnlyTheBoldLeadName() {
        assertEquals("'''Bârlivka''' (în {{uk|Бирлівка}}) a fost o comună. Bîrlivka",
                UkraineSettlementsUpdater.replaceLeadBoldName(
                        "'''Bîrlivka''' (în {{uk|Бирлівка}}) a fost o comună. Bîrlivka",
                        "Bârlivka"));
    }

    @Test
    void convertsSingleVillageCommuneArticleIntoVillageArticle() {
        String article = "{{Infocaseta Așezare\n|tip_asezare = Comună\n|nume=Hudzivka\n"
                + "|resedinta=Hudzivka\n|p1=Hudzivka\n|componenta_stil=para\n|altitudine=163\n}}\n\n"
                + "'''Hudzivka''' (în {{uk|Гудзівка}}) este o comună în [[Raionul Zvenîhorodka, Cerkasî"
                + "|raionul Zvenîhorodka]], [[regiunea Cerkasî]], [[Ucraina]], formată numai din satul de "
                + "reședință.\n== Demografie ==\n|caption=Componența lingvistică a comunei Hudzivka\n"
                + "majoritatea populației comunei Hudzivka era vorbitoare\n";
        String intro = "'''Hudzivka''' este un sat. Până în 2020, a format singur o comună.";

        assertEquals("{{Infocaseta Așezare\n|tip_asezare = Comună\n|nume=Hudzivka\n|altitudine=163\n}}\n\n"
                + intro + "\n\n{{Introducere așezare}}\n\n== Demografie ==\n"
                + "|caption=Componența lingvistică a satului Hudzivka\n"
                + "majoritatea populației satului Hudzivka era vorbitoare\n",
                UkraineSettlementsUpdater.convertSingleVillageCommuneArticle(
                        article, intro, "Hudzivka", "Hudzivka"));
    }

    @Test
    void prefersRomanianNamesOnlyInCernautiAndSelectedRaions() {
        assertTrue(UkraineSettlementsUpdater.prefersRomanianNames("Cernăuți", java.util.List.of()));
        assertTrue(UkraineSettlementsUpdater.prefersRomanianNames("Transcarpatia",
                java.util.List.of("Q103820074")));
        assertTrue(UkraineSettlementsUpdater.prefersRomanianNames("Odesa",
                java.util.List.of("Q1", "103842889")));
        assertFalse(UkraineSettlementsUpdater.prefersRomanianNames("Odesa",
                java.util.List.of("Q1")));
        assertFalse(UkraineSettlementsUpdater.prefersRomanianNames("Cerkasî",
                java.util.List.of("Q103820074")));
    }

    @Test
    void removesTipAsezareAndNumeFromInfobox() {
        assertEquals("{{Infocaseta Așezare\n|nume_nativ=Y\n}}\n'''X''' este un sat.",
                UkraineSettlementsUpdater.normalizeInfobox(
                        "{{Infocaseta Așezare\n|tip_asezare = [[Sat|Sat]]\n|nume=X\n|nume_nativ=Y\n}}\n"
                                + "'''X''' este un sat.", true));
        assertEquals("{{Infocaseta Așezare\n|nume=X\n|nume_nativ=Y\n}}\n'''X''' este un sat.",
                UkraineSettlementsUpdater.normalizeInfobox(
                        "{{Infocaseta Așezare\n|tip_asezare = [[Sat|Sat]]\n|nume=X\n|nume_nativ=Y\n}}\n"
                                + "'''X''' este un sat.", false));
        assertEquals("{{Infocaseta Așezare}}",
                UkraineSettlementsUpdater.normalizeInfobox(
                        "{{Infocaseta Așezare|tip_asezare=Sat|nume=X}}", true));
    }

    @Test
    void resolvesUkrainianNativeNameByPriority() {
        Property officialName = new Property("P1448");
        Entity single = new Entity("Q1");
        Claim only = new Claim(officialName, new LanguageString("uk", "Аполянка"));
        only.setRank(Rank.NORMAL);
        single.addClaim(officialName, only);
        single.addLabel("uk", "Мітка");
        assertEquals("Аполянка", UkraineSettlementsUpdater.ukrainianNativeName(single));

        Entity several = new Entity("Q2");
        Claim normal = new Claim(officialName, new LanguageString("uk", "Стара"));
        normal.setId("normal");
        normal.setRank(Rank.NORMAL);
        several.addClaim(officialName, normal);
        Claim preferred = new Claim(officialName, new LanguageString("uk", "Нова"));
        preferred.setId("preferred");
        preferred.setRank(Rank.PREFERRED);
        several.addClaim(officialName, preferred);
        assertEquals("Нова", UkraineSettlementsUpdater.ukrainianNativeName(several));

        Entity labelled = new Entity("Q3");
        labelled.addLabel("uk", "Мітка");
        labelled.addSitelink(new Sitelink("ukwiki", "Інша (село)"));
        assertEquals("Мітка", UkraineSettlementsUpdater.ukrainianNativeName(labelled));

        Entity sitelinked = new Entity("Q4");
        sitelinked.addSitelink(new Sitelink("ukwiki", "Аполянка (Уманський район)"));
        assertEquals("Аполянка", UkraineSettlementsUpdater.ukrainianNativeName(sitelinked));
        Entity commaTitle = new Entity("Q5");
        commaTitle.addSitelink(new Sitelink("ukwiki", "Іванівка, Черкаська область"));
        assertEquals("Іванівка", UkraineSettlementsUpdater.ukrainianNativeName(commaTitle));
    }

    @Test
    void setsNativeNameInInfobox() {
        assertEquals("{{Infocaseta Așezare\n|nume_nativ={{Nume nativ|uk|Аполянка}}\n|populație=1\n}}",
                UkraineSettlementsUpdater.setInfoboxNativeName(
                        "{{Infocaseta Așezare\n|nume_nativ=Аполянка\n|populație=1\n}}", "Аполянка"));
        assertEquals("{{Infocaseta Așezare\n|nume_nativ={{Nume nativ|uk|Аполянка}}\n|populație=1\n}}",
                UkraineSettlementsUpdater.setInfoboxNativeName(
                        "{{Infocaseta Așezare\n|populație=1\n}}", "Аполянка"));
        assertEquals("{{Infocaseta Așezare\n|nume_nativ={{Nume nativ|uk|Аполянка}}\n}}",
                UkraineSettlementsUpdater.setInfoboxNativeName("{{Infocaseta Așezare}}", "Аполянка"));
    }

    @Test
    void movesInfoboxBeforeTheLead() {
        assertEquals("{{Ciot}}\n{{Infocaseta Așezare\n|nume=X\n}}\n'''X''' este un sat.\n\n== Note ==",
                UkraineSettlementsUpdater.normalizeInfobox(
                        "{{Ciot}}\n'''X''' este un sat.\n{{Infocaseta Așezare\n|tip_asezare=Sat\n"
                                + "|nume=X\n}}\n\n== Note =="));
    }

    @Test
    void replacesBoldLeadNameOfAlreadyRenamedArticle() {
        assertEquals("'''Mejârici''' (în {{uk|Межиріч}}) a fost o comună",
                UkraineSettlementsUpdater.replaceLeadBoldName(
                        "'''Mejîrici''' (în {{uk|Межиріч}}) a fost o comună", "Mejârici"));
        assertEquals("'''Kirove''' a fost o comună",
                UkraineSettlementsUpdater.replaceLeadBoldName(
                        "'''Kirove''' a fost o comună", "Sahunivka"));
    }

    /** Writes go through WikidataCacheManager, which first checks for stored credentials. */
    private static void verifyNoOtherWikidataWrites(Wikibase wikidata) {
        verify(wikidata, org.mockito.Mockito.atLeast(0)).hasStoredCredentials();
        org.mockito.Mockito.verifyNoMoreInteractions(wikidata);
    }

    private static void addItemClaim(Entity entity, String propertyId, String targetId) {
        Property property = new Property(propertyId);
        Claim claim = new Claim(property, new Item(new Entity(targetId)));
        claim.setId(entity.getId() + "-" + propertyId + "-" + targetId);
        claim.setRank(Rank.NORMAL);
        entity.addClaim(property, claim);
    }

    private static UkraineSettlementsUpdater.SettlementTitleCandidate titleCandidate(
            String pageName, String name, String hromadaCapital, boolean urban) {
        return new UkraineSettlementsUpdater.SettlementTitleCandidate(pageName, name, "Samar", urban,
                () -> name + " (" + hromadaCapital + "), Samar", null);
    }

    @Test
    void sameNameVillagesInRaionAllGetHromadaDisambiguation() throws Exception {
        UkraineSettlementsUpdater.SettlementTitlePlan plan = UkraineSettlementsUpdater.planSettlementTitles(
                List.of(titleCandidate("Tarasivka (Pociîno-Sofiivka), Mahdalînivka", "Tarasivka", "A", false),
                        // already holds the shared title from an earlier, order-dependent run
                        titleCandidate("Tarasivka, Samar", "Tarasivka", "B", false),
                        titleCandidate("Taraso-Șevcenkivka, Mahdalînivka", "Taraso-Șevcenkivka", "A", false)),
                (title, pageName) -> true);

        assertEquals("Tarasivka (A), Samar",
                plan.titles().get("Tarasivka (Pociîno-Sofiivka), Mahdalînivka"));
        assertEquals("Tarasivka (B), Samar", plan.titles().get("Tarasivka, Samar"));
        assertEquals("Taraso-Șevcenkivka, Samar",
                plan.titles().get("Taraso-Șevcenkivka, Mahdalînivka"));
        assertEquals(List.of("Tarasivka (Pociîno-Sofiivka), Mahdalînivka", "Tarasivka, Samar"),
                plan.ambiguous().get("Tarasivka, Samar").stream()
                        .map(UkraineSettlementsUpdater.SettlementTitleCandidate::pageName).toList());
        assertEquals(1, plan.ambiguous().size());
    }

    @Test
    void singleUrbanSettlementKeepsRaionTitleAgainstSameNameVillages() throws Exception {
        UkraineSettlementsUpdater.SettlementTitlePlan plan = UkraineSettlementsUpdater.planSettlementTitles(
                List.of(titleCandidate("Tarasivka, Mejova", "Tarasivka", "A", false),
                        titleCandidate("Tarasivka (oraș)", "Tarasivka", "B", true)),
                (title, pageName) -> !"Tarasivka".equals(title));

        assertEquals("Tarasivka (A), Samar", plan.titles().get("Tarasivka, Mejova"));
        assertEquals("Tarasivka, Samar", plan.titles().get("Tarasivka (oraș)"));
        assertTrue(plan.ambiguous().isEmpty());
    }

    @Test
    void composesSettlementDisambiguationPage() {
        String text = UkraineSettlementsUpdater.settlementDisambiguationText("Tarasivka", "Q1",
                "Samar", "Dnipropetrovsk", List.of(
                        new UkraineSettlementsUpdater.DisambiguationEntry("Tarasivka (Vasîlkivka), Samar",
                                "Tarasivka", "Q3", "comunitatea teritorială rurală Vasîlkivka"),
                        new UkraineSettlementsUpdater.DisambiguationEntry("Tarasivka (Andriivka), Samar",
                                "Tarasivka", "Q2", "comunitatea teritorială rurală Andriivka")));

        assertEquals("În {{Ill-wd|Q1|3=raionul Samar}} din [[regiunea Dnipropetrovsk]], [[Ucraina]], "
                + "există mai multe localități cu numele '''Tarasivka''':\n"
                + "* [[Tarasivka (Andriivka), Samar|Tarasivka]], "
                + "{{Ill-wd|Q2|3=comunitatea teritorială rurală Andriivka}}\n"
                + "* [[Tarasivka (Vasîlkivka), Samar|Tarasivka]], "
                + "{{Ill-wd|Q3|3=comunitatea teritorială rurală Vasîlkivka}}\n"
                + "\n{{Dezambiguizare}}", text);
    }

    private static final class TestableUpdater extends UkraineSettlementsUpdater {
        private void setServices(Wiki wiki, Wikibase wikidata) {
            this.wiki = wiki;
            this.dwiki = wikidata;
        }

        private void setTransliterationService(IcuTransliterationService service) {
            this.transliterationService = service;
        }

        private void setWikidataLabelsReport(java.io.PrintWriter report) throws Exception {
            java.lang.reflect.Field field =
                    UkraineSettlementsUpdater.class.getDeclaredField("wikidataLabelsReport");
            field.setAccessible(true);
            field.set(this, report);
        }

        private void markWikidataLoggedIn() throws Exception {
            java.lang.reflect.Field field =
                    UkraineSettlementsUpdater.class.getDeclaredField("wikidataLoggedIn");
            field.setAccessible(true);
            field.set(this, true);
        }

        private void setUkwiki(Wiki ukWiki) {
            this.ukWiki = ukWiki;
        }

        private String resolveHistoricalRaionNameForTest(Entity entity, String regionName) {
            return resolveHistoricalRaionName(entity,
                    prefersRomanianNames(regionName, java.util.List.of()));
        }
    }
}
