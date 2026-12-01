package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 06D-2 Option 1: an in-process, versioned SYNTHETIC_TEST_ONLY source provider for the eleven Stage 05 revision kinds.
 * No Oracle table backs it and nothing is written anywhere; it is never a formal source.
 *
 * <p>Each publication issues a token bound to authority, source, scope, revision, content digest (JCS-SHA256),
 * revocation generation and a never-reused issue sequence, so a revision restored to an earlier value (ABA) is still a
 * different token. A revision is immutable: republishing it with other content is refused. Revocation and expiry are
 * judged against the injected {@link SyntheticClock}. Every content must carry {@code "approval":
 * "SYNTHETIC_TEST_ONLY"}; FORMAL mode is refused at construction. The append-only history can be replayed against an
 * archive of contents, which re-checks each digest.</p>
 */
public final class SyntheticSourceRegistry {
    public static final String APPROVAL = "SYNTHETIC_TEST_ONLY";
    /** The eleven revision kinds of {@code hc-scheduler-dynamic/0.1}, in contract order. */
    public static final List<String> KINDS = List.of("baseline", "session", "ruleset", "calendar", "demands",
            "executions", "observations", "locks", "travel", "policy", "scope");
    private static final String PATH = "sources";
    private static final ObjectMapper JSON = new ObjectMapper();

    public record Token(String kind, String authorityId, String sourceRef, String scopeRef, String revision,
                        String contentDigest, long revocationGeneration, long issueSeq, Instant validFrom,
                        Instant validUntil) {}

    public record Event(long seq, String action, String kind, String authorityId, String sourceRef, String scopeRef,
                        String revision, String contentDigest, Instant validFrom, Instant validUntil, String reason) {}

    private record Entry(Token token, byte[] canonical, boolean revoked) {}

    private final SyntheticClock clock;
    private final Map<String, Entry> current = new HashMap<>();
    private final Map<String, Long> generations = new HashMap<>();
    private final Map<String, String> revisionDigests = new HashMap<>();
    private final Map<String, byte[]> archive = new LinkedHashMap<>();
    private final List<Event> history = new ArrayList<>();
    private long seq;

    public SyntheticSourceRegistry(Mode mode, SyntheticClock clock) {
        if (mode != Mode.SYNTHETIC) throw refused("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        this.clock = Objects.requireNonNull(clock);
    }

    public SyntheticClock clock() { return clock; }

    /** Publishes a new token for {@code kind}; the previous token of that kind is superseded. */
    public synchronized Token publish(String kind, String authorityId, String sourceRef, String scopeRef,
                                      String revision, JsonNode content, Instant validFrom, Instant validUntil) {
        check(KINDS.contains(kind), "INPUT_INVALID", "SOURCE_KIND_UNKNOWN");
        check(present(authorityId) && present(sourceRef) && present(scopeRef) && present(revision),
                "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        check(validFrom != null && validUntil != null && validFrom.isBefore(validUntil),
                "INPUT_INVALID", "SOURCE_VALIDITY_INVALID");
        check(content != null && content.isObject() && APPROVAL.equals(content.path("approval").textValue()),
                "ACCESS_DENIED", "SYNTHETIC_MARKER_MISSING");
        byte[] canonical = SchedulerContractHashes.canonical(content);
        String digest = SchedulerContractHashes.hash(content);
        String key = kind + "\u0000" + revision;
        String previous = revisionDigests.putIfAbsent(key, digest);
        check(previous == null || previous.equals(digest), "INPUT_INVALID", "SOURCE_REVISION_REUSED");
        seq++;
        var token = new Token(kind, authorityId, sourceRef, scopeRef, revision, digest,
                generations.getOrDefault(kind, 0L), seq, validFrom, validUntil);
        current.put(kind, new Entry(token, canonical, false));
        archive.putIfAbsent(digest, canonical.clone());
        history.add(new Event(seq, "PUBLISH", kind, authorityId, sourceRef, scopeRef, revision, digest, validFrom,
                validUntil, null));
        return token;
    }

    /** Revokes the current token of {@code kind}; it stays unusable until a new publication. */
    public synchronized void revoke(String kind, String reason) {
        var entry = current.get(kind);
        check(entry != null, "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        check(present(reason), "INPUT_INVALID", "REVOCATION_REASON_MISSING");
        generations.merge(kind, 1L, Long::sum);
        seq++;
        current.put(kind, new Entry(entry.token(), entry.canonical(), true));
        var t = entry.token();
        history.add(new Event(seq, "REVOKE", kind, t.authorityId(), t.sourceRef(), t.scopeRef(), t.revision(),
                t.contentDigest(), t.validFrom(), t.validUntil(), reason));
    }

    /** The usable token of {@code kind} now: present, not revoked, inside its validity, content intact. */
    public synchronized Token current(String kind) {
        var entry = current.get(kind);
        check(entry != null, "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        check(!entry.revoked(), "STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED");
        var now = clock.instant();
        var token = entry.token();
        check(!now.isBefore(token.validFrom()) && now.isBefore(token.validUntil()),
                "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        check(token.contentDigest().equals(SchedulerContractHashes.hash(parse(entry.canonical()))),
                "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
        return token;
    }

    /** All eleven usable tokens, in contract order; any missing, revoked, expired or altered kind refuses. */
    public synchronized Map<String, Token> currentAll() {
        var tokens = new LinkedHashMap<String, Token>();
        for (String kind : KINDS) tokens.put(kind, current(kind));
        return tokens;
    }

    /** The content bound to {@code token}, only while that exact token is still the current one. */
    public synchronized JsonNode content(Token token) {
        Objects.requireNonNull(token);
        check(token.equals(current(token.kind())), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        return parse(current.get(token.kind()).canonical());
    }

    public synchronized List<Event> history() { return List.copyOf(history); }

    /** Content archive by digest, for replay. Each value is a copy. */
    public synchronized Map<String, JsonNode> archive() {
        var copy = new LinkedHashMap<String, JsonNode>();
        archive.forEach((digest, bytes) -> copy.put(digest, parse(bytes)));
        return copy;
    }

    /**
     * Rebuilds a registry from its history and a content archive. Every content is re-hashed against the digest the
     * history recorded, and every issue sequence must reproduce exactly.
     */
    public static SyntheticSourceRegistry replay(SyntheticClock clock, List<Event> events, Map<String, JsonNode> contents) {
        var registry = new SyntheticSourceRegistry(Mode.SYNTHETIC, clock);
        for (var event : events) {
            if ("PUBLISH".equals(event.action())) {
                var content = contents.get(event.contentDigest());
                check(content != null, "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
                check(event.contentDigest().equals(SchedulerContractHashes.hash(content)),
                        "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
                var token = registry.publish(event.kind(), event.authorityId(), event.sourceRef(), event.scopeRef(),
                        event.revision(), content, event.validFrom(), event.validUntil());
                check(token.issueSeq() == event.seq(), "INPUT_INVALID", "SOURCE_REPLAY_DIVERGED");
            } else if ("REVOKE".equals(event.action())) {
                registry.revoke(event.kind(), event.reason());
                check(registry.seq == event.seq(), "INPUT_INVALID", "SOURCE_REPLAY_DIVERGED");
            } else {
                throw refused("INPUT_INVALID", "SOURCE_REPLAY_DIVERGED");
            }
        }
        return registry;
    }

    private static JsonNode parse(byte[] canonical) {
        try {
            return JSON.readTree(canonical);
        } catch (IOException failure) {
            throw refused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
        }
    }

    private static boolean present(String value) { return value != null && !value.isBlank(); }

    private static void check(boolean valid, String status, String code) {
        if (!valid) throw refused(status, code);
    }

    static SchedulerContractException refused(String status, String code) {
        return new SchedulerContractException(status, code, PATH);
    }

    @Override public String toString() { return "SyntheticSourceRegistry[SYNTHETIC_TEST_ONLY]"; }
}
