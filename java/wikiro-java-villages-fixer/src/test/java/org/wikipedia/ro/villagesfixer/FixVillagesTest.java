package org.wikipedia.ro.villagesfixer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FixVillagesTest {
    @Test
    void removesHtmlTagsFromWikidataCaptions() {
        assertEquals("[[Sat]] în cadrul sat", FixVillages
            .sanitizeWikidataCaption("<span class=\"note\">[[Sat]]</span> în <BR/><em>cadrul</em> sat"));
    }

    @Test
    void preservesWikitextFormatting() {
        assertEquals("''Vedere'' {{!}} {{ro|test}}", FixVillages
            .sanitizeWikidataCaption("<small>''Vedere''</small> {{!}} {{ro|test}}"));
    }

    @Test
    void removesHtmlComments() {
        assertEquals("[[Sat]] descriere", FixVillages
            .sanitizeWikidataCaption("[[Sat]]<!-- text\nintern --> descriere"));
    }

    @Test
    void handlesMissingCaptionAndTrimsAfterRemoval() {
        assertEquals("", FixVillages.sanitizeWikidataCaption(null));
        assertEquals("", FixVillages.sanitizeWikidataCaption("  <div> </div>  "));
    }
}
