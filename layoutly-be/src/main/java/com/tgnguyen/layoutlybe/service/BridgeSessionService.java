package com.tgnguyen.layoutlybe.service;

import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pairs the web app (layoutly-fe) with the Figma plugin using a short code.
 * Web creates session -> plugin enters code -> web requests sync -> plugin
 * polls,
 * exports design and posts /api/bridge/import with sessionCode -> web receives
 * snapshotId.
 */
@Service
public class BridgeSessionService {
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 6;
    private static final Duration SESSION_TTL = Duration.ofHours(2);
    private static final Duration PLUGIN_ONLINE_WINDOW = Duration.ofSeconds(8);

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    /**
     * Header the Figma plugin sends to act for the account that created the pairing
     * code.
     */
    public static final String PAIR_HEADER = "X-Layoutly-Pair-Code";

    public SessionView create(UUID owner) {
        purgeExpired();
        String code;
        Session session;
        do {
            code = randomCode();
            session = new Session(code, owner, Instant.now().plus(SESSION_TTL));
        } while (sessions.putIfAbsent(code, session) != null);
        return session.view();
    }

    public SessionView get(String code, UUID owner) {
        return requireOwned(code, owner).view();
    }

    public SessionView requestSync(String code, String scope, UUID owner) {
        Session session = requireOwned(code, owner);
        session.requestSync("PAGE".equalsIgnoreCase(scope) ? "PAGE" : "SELECTION");
        return session.view();
    }

    public Command poll(String code) {
        return require(code).poll();
    }

    public void attachSnapshot(String code, String snapshotId) {
        require(code).attachSnapshot(snapshotId);
    }

    /** Account behind a live code, or null. */
    public UUID ownerOf(String code) {
        Session session = find(code);
        return session == null ? null : session.owner;
    }

    /** True only for snapshots the plugin uploaded with this code. */
    public boolean owns(String code, String snapshotId) {
        Session session = find(code);
        return session != null && session.snapshotIds.contains(snapshotId);
    }

    public void revoke(UUID owner) {
        sessions.values().removeIf(session -> session.owner.equals(owner));
    }

    public Session requireOwned(String code, UUID owner) {
        Session session = require(code);
        if (!session.owner.equals(owner))
            throw unknownCode();
        return session;
    }

    public Session require(String code) {
        Session session = find(code);
        if (session == null)
            throw unknownCode();
        return session;
    }

    private static IllegalArgumentException unknownCode() {
        return new IllegalArgumentException("Ma ket noi khong ton tai hoac da het han.");
    }

    private Session find(String code) {
        String normalized = normalize(code);
        Session session = sessions.get(normalized);
        if (session == null || session.expiresAt.isBefore(Instant.now())) {
            sessions.remove(normalized);
            return null;
        }
        return session;
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        sessions.values().removeIf(session -> session.expiresAt.isBefore(now));
    }

    private String randomCode() {
        StringBuilder builder = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++)
            builder.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return builder.toString();
    }

    static String normalize(String code) {
        return code == null ? "" : code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    public record Command(int id, String scope) {
    }

    public record SessionView(String code, boolean pluginConnected, String snapshotId, Instant snapshotAt,
            String pendingScope, Instant expiresAt) {
    }

    public static final class Session {
        private final String code;
        private final UUID owner;
        private final Set<String> snapshotIds = ConcurrentHashMap.newKeySet();
        private final Instant expiresAt;
        private Instant pluginSeenAt;
        private String snapshotId;
        private Instant snapshotAt;
        private String pendingScope;
        private int commandId;

        private Session(String code, UUID owner, Instant expiresAt) {
            this.code = code;
            this.owner = owner;
            this.expiresAt = expiresAt;
        }

        private synchronized void requestSync(String scope) {
            this.pendingScope = scope;
            this.commandId++;
        }

        private synchronized Command poll() {
            this.pluginSeenAt = Instant.now();
            if (pendingScope == null)
                return null;
            Command command = new Command(commandId, pendingScope);
            this.pendingScope = null;
            return command;
        }

        private synchronized void attachSnapshot(String snapshotId) {
            this.snapshotIds.add(snapshotId);
            this.snapshotId = snapshotId;
            this.snapshotAt = Instant.now();
            this.pluginSeenAt = this.snapshotAt;
        }

        private synchronized SessionView view() {
            boolean online = pluginSeenAt != null
                    && pluginSeenAt.isAfter(Instant.now().minus(PLUGIN_ONLINE_WINDOW));
            return new SessionView(code, online, snapshotId, snapshotAt, pendingScope, expiresAt);
        }
    }
}
