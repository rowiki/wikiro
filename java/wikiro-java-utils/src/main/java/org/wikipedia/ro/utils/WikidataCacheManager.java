package org.wikipedia.ro.utils;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.wikibase.Wikibase;
import org.wikibase.WikibaseException;
import org.wikipedia.ro.cache.Cache;
import org.wikipedia.ro.cache.WikidataEntitiesCache;

public class WikidataCacheManager {
    private static final int MALFORMED_RESPONSE_MAX_ATTEMPTS = 3;
    private static final long MALFORMED_RESPONSE_BACKOFF_MILLIS = 1000;
    private static WikidataEntitiesCache wikidataCache = null;
    
    public static WikidataEntitiesCache getWikidataEntitiesCache(Wikibase wikidata) {
        if (null == wikidataCache) {
            wikidataCache = new WikidataEntitiesCache(wikidata);
        }
        return wikidataCache;
    }

    public static <T> T execute(Wikibase wikidata, Wikibase.WikibaseOperation<T> operation)
        throws IOException, WikibaseException {
        for (int attempt = 1; ; attempt++) {
            try {
                return wikidata.hasStoredCredentials()
                    ? wikidata.executeWithRelogin(operation)
                    : operation.execute();
            } catch (IOException | WikibaseException e) {
                if (attempt >= MALFORMED_RESPONSE_MAX_ATTEMPTS
                    || !isMalformedResponse(e)) {
                    throw e;
                }
                try {
                    Thread.sleep(MALFORMED_RESPONSE_BACKOFF_MILLIS * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    private static boolean isMalformedResponse(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && (message.contains("Content is not allowed in prolog")
                || message.contains("Premature end of file")
                || message.contains("Error parsing entity"))) {
                return true;
            }
        }
        return false;
    }
    
    private static Map<Wikibase, Cache<String, IOException>> redirectCaches = new HashMap<>();
    
    public static String getCachedRedirect(final Wikibase wiki, String s) throws IOException {
        if (!redirectCaches.containsKey(wiki)) {
            redirectCaches.put(wiki, new Cache<>(key -> {
                try {
                    // Relogin and retry once if the session dropped, instead of failing outright
                    return execute(wiki, () -> wiki
                        .resolveRedirects(Stream.ofNullable(key).filter(Objects::nonNull).collect(Collectors.toList()))
                        .stream().findFirst().orElse(key));
                } catch (WikibaseException e) {
                    throw new IOException("Failed to resolve redirect for " + key, e);
                }
            }));
        }
        return redirectCaches.get(wiki).get(s);
    }
    
    /**
     * Clears all caches. This method is intended for testing purposes only.
     */
    public static void clearCaches() {
        wikidataCache = null;
        redirectCaches.clear();
    }

}
