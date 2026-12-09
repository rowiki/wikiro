package org.wikipedia.ro.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.wikibase.Wikibase;
import org.wikibase.Wikibase.WikibaseOperation;

class WikidataCacheManagerTest {

    @Test
    void executesAnonymousOperationsWithoutRelogin() throws Exception {
        Wikibase wikidata = mock(Wikibase.class);
        when(wikidata.hasStoredCredentials()).thenReturn(false);
        WikibaseOperation<String> operation = () -> "anonymous";

        assertEquals("anonymous", WikidataCacheManager.execute(wikidata, operation));

        verify(wikidata, never()).executeWithRelogin(any());
    }

    @Test
    void executesAuthenticatedOperationsWithReloginSupport() throws Exception {
        Wikibase wikidata = mock(Wikibase.class);
        AtomicInteger calls = new AtomicInteger();
        when(wikidata.hasStoredCredentials()).thenReturn(true);
        when(wikidata.executeWithRelogin(any()))
                .thenAnswer(invocation -> {
                    calls.incrementAndGet();
                    return "authenticated";
                });

        assertEquals("authenticated", WikidataCacheManager.execute(
                wikidata, () -> "authenticated"));

        assertEquals(1, calls.get());
        verify(wikidata).executeWithRelogin(any());
    }
}
