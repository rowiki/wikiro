package org.wikipedia.ro.java.citation;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

public class CitationCompleterTest
{
    @Test
    public void detectsPageInDevelopment()
    {
        assertTrue(CitationCompleter.isPageInDevelopment(List.of("Categorie:Pagini în curs de dezvoltare")));
        assertFalse(CitationCompleter.isPageInDevelopment(List.of("Categorie:Articole despre teste")));
    }
}
