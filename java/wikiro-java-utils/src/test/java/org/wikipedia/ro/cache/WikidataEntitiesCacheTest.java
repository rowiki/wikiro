package org.wikipedia.ro.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.wikibase.Wikibase;
import org.wikibase.WikibaseException;
import org.wikibase.data.Entity;

class WikidataEntitiesCacheTest {

    @Test
    void returnsCachedEntityForRepeatedArticleLookup() throws Exception {
        Wikibase wikidata = mock(Wikibase.class);
        when(wikidata.hasStoredCredentials()).thenReturn(false);
        Entity entity = new Entity("Q1");
        when(wikidata.getWikibaseItemBySiteAndTitle("ukwiki", "Громада"))
                .thenReturn(entity);
        WikidataEntitiesCache cache = new WikidataEntitiesCache(wikidata);

        assertSame(entity, cache.getByArticle("ukwiki", "Громада"));
        assertSame(entity, cache.getByArticle("ukwiki", "Громада"));

        verify(wikidata, times(1))
                .getWikibaseItemBySiteAndTitle("ukwiki", "Громада");
    }

    @Test
    void writesRefreshTheCachedEntityAndReportApiErrors() throws Exception {
        Wikibase wikidata = mock(Wikibase.class);
        when(wikidata.hasStoredCredentials()).thenReturn(false);
        when(wikidata.getWikibaseItemBySiteAndTitle("rowiki", "Antonivka"))
                .thenReturn(new Entity("Q1"));
        Entity updated = new Entity("Q1");
        when(wikidata.getWikibaseItemById("Q1")).thenReturn(updated);
        doThrow(new UnknownError("MW API error. Server response was: <api><error"
                + " code=\"modification-failed\" info=\"Item [[Q2|Q2]] already has label"
                + " &quot;Antonivka&quot; associated with language code ro, using the same"
                + " description text.\"></error></api>"))
                .when(wikidata).setDescription("Q1", "ro", "sat");
        WikidataEntitiesCache cache = new WikidataEntitiesCache(wikidata);
        cache.getByArticle("rowiki", "Antonivka");

        cache.setLabel("Q1", "ro", "Antonivka");
        assertSame(updated, cache.getByArticle("rowiki", "Antonivka"));
        WikibaseException e = assertThrows(WikibaseException.class,
                () -> cache.setDescription("Q1", "ro", "sat"));
        assertEquals("Item [[Q2|Q2]] already has label \"Antonivka\" associated with language"
                + " code ro, using the same description text.", e.getMessage());
    }
}
