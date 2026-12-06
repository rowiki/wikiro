package org.wikipedia.ro.java;

import java.io.IOException;

import org.junit.Test;
import org.wikibase.Wikibase;
import org.wikibase.WikibaseException;
import org.wikipedia.Wiki;
import org.wikipedia.ro.cache.WikidataEntitiesCache;
import org.wikipedia.ro.java.lister.generators.DefaultListGenerator;

public class TestDefaultListGenerator
{
    //@Test
    public void testPrimeMinistersOfIndia() throws IOException, WikibaseException {
        Wikibase wikibase = new Wikibase();
        Wiki rowiki = Wiki.newSession("ro.wikipedia.org");
        WikidataEntitiesCache cache = new WikidataEntitiesCache(wikibase);
        DefaultListGenerator sut = new DefaultListGenerator(rowiki, cache);
        
        String listContent = sut.generateListContent(cache.get("Q192711"), "Utilizator:Andrebot/Listă de prim-miniștri");
        
    }
    
    @Test
    public void testCommunesOfMacedonia() throws IOException, WikibaseException {
        Wikibase wikibase = new Wikibase();
        Wiki rowiki = Wiki.newSession("ro.wikipedia.org");
        WikidataEntitiesCache cache = new WikidataEntitiesCache(wikibase);
        DefaultListGenerator sut = new DefaultListGenerator(rowiki, cache);
        
        String listContent = sut.generateListContent(null, "Utilizator:Andrebot/Listă de comune Macedonia de Nord");
        
    }
}
