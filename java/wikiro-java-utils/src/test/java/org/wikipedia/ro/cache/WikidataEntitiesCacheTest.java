package org.wikipedia.ro.cache;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.wikibase.Wikibase;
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
}
