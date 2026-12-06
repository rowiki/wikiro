package org.wikipedia.ro.ukraine;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.ListIterator;

import javax.security.auth.login.FailedLoginException;
import javax.security.auth.login.LoginException;

import org.wikibase.WikibaseException;
import org.wikipedia.Wiki;
import org.wikipedia.ro.utility.AbstractExecutable;

public class SlartibotContributionsLister extends AbstractExecutable {

    private static final String USERNAME = "Slartibot";
    private static final OffsetDateTime START =
            OffsetDateTime.of(2026, 12, 1, 15, 25, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime END =
            OffsetDateTime.of(2026, 12, 1, 17, 25, 0, 0, ZoneOffset.UTC);
    private static final String UNDO_SUMMARY =
            "Anularea modificărilor efectuate accidental în 1 decembrie 2026, 15:25–17:25 UTC";

    private final boolean undo;

    private SlartibotContributionsLister(boolean undo) {
        this.undo = undo;
    }

    public static void main(String[] args) throws IOException, LoginException, WikibaseException {
        boolean undo = List.of(args).contains("--undo");
        SlartibotContributionsLister lister = new SlartibotContributionsLister(undo);
        try {
            lister.init();
            lister.execute();
        } finally {
            if (lister.wiki != null && lister.wiki.getCurrentUser() != null) {
                lister.wiki.logout();
            }
        }
    }

    @Override
    protected void init() throws IOException, FailedLoginException {
        wiki = Wiki.newSession("ro.wikipedia.org");
        wiki.setMaxLag(25);
        if (undo) {
            wikiCreds = identifyCredentials("rowiki");
            wiki.login(wikiCreds.username, wikiCreds.password);
            wiki.setMarkBot(true);
            wiki.setAssertionMode(Wiki.ASSERT_USER);
        }
    }

    @Override
    protected void execute() throws IOException, LoginException {
        Wiki.RequestHelper helper = wiki.new RequestHelper()
                .withinDateRange(START, END)
                .reverse(true);
        List<Wiki.Revision> contributions = wiki.contribs(USERNAME, helper);

        System.out.printf("Contributions by %s from %s through %s:%n",
                USERNAME, format(START), format(END));
        for (Wiki.Revision contribution : contributions) {
            validateContribution(contribution);
            System.out.printf("%s | %s | %+d bytes | %s | %s%n",
                    format(contribution.getTimestamp()),
                    contribution.getTitle(),
                    contribution.getSizeDiff(),
                    contribution.getComment() == null ? "[no summary]" : contribution.getComment(),
                    contribution.permanentUrl());
        }
        System.out.printf("Total: %d%n", contributions.size());

        if (!undo) {
            System.out.println("Dry run: pass --undo to revert each revision individually.");
            return;
        }

        ListIterator<Wiki.Revision> iterator = contributions.listIterator(contributions.size());
        while (iterator.hasPrevious()) {
            Wiki.Revision contribution = iterator.previous();
            System.out.printf("Undoing %s on %s%n",
                    contribution.getID(), contribution.getTitle());
            wiki.undo(contribution, null, UNDO_SUMMARY, false, true);
        }
        System.out.printf("Undone: %d%n", contributions.size());
    }

    private static void validateContribution(Wiki.Revision contribution) {
        if (!USERNAME.equals(contribution.getUser())) {
            throw new IllegalStateException("Unexpected contributor on revision "
                    + contribution.getID());
        }
        if (contribution.getTimestamp().isBefore(START)
                || contribution.getTimestamp().isAfter(END)) {
            throw new IllegalStateException("Unexpected timestamp on revision "
                    + contribution.getID());
        }
    }

    private static String format(OffsetDateTime timestamp) {
        return timestamp.withOffsetSameInstant(ZoneOffset.UTC)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
