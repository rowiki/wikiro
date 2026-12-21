package org.wikipedia.ro.cache;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.wikibase.Wikibase;
import org.wikibase.WikibaseException;
import org.wikibase.data.Entity;
import org.wikipedia.ro.utils.WikidataCacheManager;

public class WikidataEntitiesCache {

    private Wikibase wikidata;
    private final Map<String, Entity> qIdIndex = new HashMap<>();
    private final Map<String, String> articleIndex = new HashMap<>();

    public WikidataEntitiesCache(Wikibase wikidata) {
        super();
        this.wikidata = wikidata;
    }

    public Entity get(String id) throws IOException, WikibaseException {
        Entity entity = qIdIndex.get(id);
        if (null == entity) {
            entity = WikidataCacheManager.execute(
                wikidata, () -> wikidata.getWikibaseItemById(id));
            qIdIndex.put(id, entity);
        }
        return entity;
    }

    public Entity getByArticle(String wiki, String title) throws IOException, WikibaseException {
        String key = String.format("%s:%s", wiki, title);
        String qId = articleIndex.get(key);
        if (qId != null) {
            return get(qId);
        }
        Entity ent = WikidataCacheManager.execute(
            wikidata, () -> wikidata.getWikibaseItemBySiteAndTitle(wiki, title));
        if (null != ent) {
            articleIndex.put(key, ent.getId());
            qIdIndex.put(ent.getId(), ent);
            return ent;
        }
        return null;
    }

    public Entity get(Entity ent) throws IOException, WikibaseException {
        return get(ent.getId());
    }

    public void invalidate(Entity ent) {
        invalidate(ent.getId());
    }

    public void invalidate(String id) {
        qIdIndex.remove(id);
    }
    
    public Wikibase getWiki() {
        return wikidata;
    }

    public Entity refresh(Entity ent) throws IOException, WikibaseException {
        invalidate(ent);
        return get(ent);
    }

    public void setLabel(String id, String language, String label) throws IOException, WikibaseException {
        write(id, () -> wikidata.setLabel(id, language, label));
    }

    public void setDescription(String id, String language, String description)
        throws IOException, WikibaseException {
        write(id, () -> wikidata.setDescription(id, language, description));
    }

    public void addAliases(String id, String language, List<String> aliases)
        throws IOException, WikibaseException {
        write(id, () -> wikidata.addAliases(id, language, aliases));
    }

    /** Sets the sitelink of the item to the given page; an empty title removes the sitelink. */
    public void setSitelink(String id, String site, String title) throws IOException, WikibaseException {
        write(id, () -> {
            wikidata.setSitelink(id, site, title);
            articleIndex.values().removeIf(id::equals);
        });
    }

    @FunctionalInterface
    private interface WriteOperation {
        void run() throws IOException, WikibaseException;
    }

    private static final Pattern API_ERROR_INFO_PATTERN = Pattern.compile("<error [^>]*info=\"([^\"]*)\"");

    /**
     * Runs a write with the same relogin/retry handling as reads, then drops the cached entity.
     * wiki-java reports MediaWiki API errors (e.g. label/description conflicts) as unchecked
     * {@link UnknownError}s; these become {@link WikibaseException}s carrying the API error info.
     */
    private void write(String id, WriteOperation operation) throws IOException, WikibaseException {
        try {
            WikidataCacheManager.execute(wikidata, () -> {
                operation.run();
                return null;
            });
        } catch (UnknownError | SecurityException e) {
            throw new WikibaseException(apiErrorInfo(e.getMessage()), e);
        } finally {
            invalidate(id);
        }
    }

    static String apiErrorInfo(String message) {
        Matcher matcher = API_ERROR_INFO_PATTERN.matcher(null == message ? "" : message);
        if (!matcher.find()) {
            return message;
        }
        return matcher.group(1).replace("&quot;", "\"").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&#039;", "'").replace("&amp;", "&");
    }
}
