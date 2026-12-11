package com.talentforge.api.summary;

import com.talentforge.api.interview.Interview;
import com.talentforge.api.scorecard.Scorecard;
import com.talentforge.api.scorecard.ScorecardRating;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The evidence for one summary, built with ordinary code from submitted
 * scorecards: per scorecard its written summary, then one item per rated
 * criterion. Items are numbered E1, E2, ... in interview order, then
 * submission order, so the same scorecards always give the same pack and the
 * same SHA-256.
 */
public record EvidencePack(List<EvidenceItem> items, String sha256, boolean truncated) {

    /** Upper bound on items sent to a model (also a CHECK in V10). */
    public static final int MAX_ITEMS = 60;
    static final int MAX_SUMMARY_CHARS = 600;
    static final int MAX_NOTES_CHARS = 400;

    private static final Map<Integer, String> SCALE =
            Map.of(1, "Does not meet", 2, "Partly meets", 3, "Meets", 4, "Exceeds");

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public Set<String> ids() {
        return items.stream().map(EvidenceItem::id).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public static Set<String> ids(List<EvidenceItem> items) {
        return items.stream().map(EvidenceItem::id).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public Set<UUID> interviewIds() {
        return interviewIds(items);
    }

    public static Set<UUID> interviewIds(List<EvidenceItem> items) {
        return items.stream().map(EvidenceItem::interviewId).filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Builds the pack from submitted scorecards the caller may read.
     * Scorecards whose interview is not in {@code interviews} are ignored;
     * whole scorecards are dropped once {@link #MAX_ITEMS} would be exceeded.
     */
    public static EvidencePack from(List<Interview> interviews, List<Scorecard> submitted) {
        List<UUID> order = interviews.stream()
                .sorted(Comparator.comparing(Interview::getStartsAt).thenComparing(Interview::getId))
                .map(Interview::getId).toList();
        List<Scorecard> cards = submitted.stream()
                .filter(card -> order.contains(card.getInterviewId()))
                .sorted(Comparator.<Scorecard>comparingInt(card -> order.indexOf(card.getInterviewId()))
                        .thenComparing(Scorecard::getSubmittedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Scorecard::getId))
                .toList();

        List<EvidenceItem> items = new ArrayList<>();
        boolean truncated = false;
        for (Scorecard card : cards) {
            List<EvidenceItem> forCard = new ArrayList<>();
            String summary = EvidenceText.clean(card.getSummary(), MAX_SUMMARY_CHARS);
            if (summary != null) {
                forCard.add(new EvidenceItem(null, EvidenceItem.SCORECARD_SUMMARY, card.getInterviewId(),
                        card.getId(), null, null, summary));
            }
            card.getRatings().stream()
                    .sorted(Comparator.comparing(ScorecardRating::getCriterion))
                    .forEach(rating -> forCard.add(ratingItem(card, rating)));
            if (items.size() + forCard.size() > MAX_ITEMS) {
                truncated = true;
                break;
            }
            items.addAll(forCard);
        }
        List<EvidenceItem> numbered = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            EvidenceItem item = items.get(i);
            numbered.add(new EvidenceItem("E" + (i + 1), item.kind(), item.interviewId(), item.scorecardId(),
                    item.criterion(), item.rating(), item.text()));
        }
        return new EvidencePack(List.copyOf(numbered), sha256(numbered), truncated);
    }

    private static EvidenceItem ratingItem(Scorecard card, ScorecardRating rating) {
        StringBuilder text = new StringBuilder()
                .append(rating.getCriterion().label()).append(": rated ").append(rating.getRating())
                .append(" of 4 (").append(SCALE.get(rating.getRating())).append(").");
        String notes = EvidenceText.clean(rating.getNotes(), MAX_NOTES_CHARS);
        if (notes != null) {
            text.append(" Notes: ").append(notes);
        }
        return new EvidenceItem(null, EvidenceItem.RATING, card.getInterviewId(), card.getId(),
                rating.getCriterion().key(), rating.getRating(), text.toString());
    }

    /** SHA-256 over every field of every item, separated by control characters the cleaned text cannot hold. */
    static String sha256(List<EvidenceItem> items) {
        StringBuilder canonical = new StringBuilder();
        for (EvidenceItem item : items) {
            canonical.append(item.id()).append('\u001f').append(item.kind()).append('\u001f')
                    .append(item.interviewId()).append('\u001f').append(item.scorecardId()).append('\u001f')
                    .append(item.criterion()).append('\u001f').append(item.rating()).append('\u001f')
                    .append(item.text()).append('\u001e');
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
