package org.wikipedia.ro.java;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/**
 * Unit test for simple App.
 */
public class AppTest {
    @Test
    public void detectsDevelopmentCategory() {
        assertTrue(TranslationManager.isPageInDevelopment(List.of("Categorie:Pagini în curs de dezvoltare")));
        assertFalse(TranslationManager.isPageInDevelopment(List.of("Categorie:Articole despre teste")));
    }

    @Test
    public void addsDeferredTranslationInsidePreBlock() {
        String pageText = "Intro\n<pre>\nExisting|en\n</pre>\nFooter";

        assertEquals("Intro\n<pre>\nExisting|en\nNew page|fr\n</pre>\nFooter",
            TranslationManager.addDeferredTranslation(pageText, "New page", "fr"));
    }

    @Test
    public void doesNotAddDeferredTranslationTwice() {
        String pageText = "<pre>\nExisting page|de\n</pre>";

        assertEquals(pageText, TranslationManager.addDeferredTranslation(pageText, "Existing page", "en"));
    }
}
