package com.iflytek.astron.console.hub.service.chat.springai;

import com.alibaba.fastjson2.JSONObject;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Request-scoped context shared with tool callbacks during a single agent chat turn: collects tool
 * traces, forwards progress notices, and carries the turn's deadline and cancellation so nested
 * sub-agent calls stop when the turn ends.
 */
public class ChatToolContext {

    private final String userId;
    private final List<JSONObject> traceEntries = new ArrayList<>();
    private final Set<String> consumedEvidenceTraceIds = new HashSet<>();
    private final Set<String> reservedEvidenceTraceIds = new HashSet<>();
    private final Set<Long> independentDeliberationIds = new HashSet<>();
    private final Set<Long> critiqueDeliberationIds = new HashSet<>();
    /** Experts already attempted during an active quality-gated collaboration. */
    private final Set<Integer> collaborationExpertBotIds = new HashSet<>();
    /** The whole deliberation shares a finite external-research budget. */
    private int collaborationWebSearchCalls;
    private volatile Consumer<JSONObject> progressListener;
    /** Epoch millis by which tool work (sub-agents) must finish; {@code Long.MAX_VALUE} = none. */
    private volatile long deadlineMillis = Long.MAX_VALUE;
    private final Sinks.One<Boolean> cancelSink = Sinks.one();
    private volatile boolean cancelled;
    private volatile Consumer<JSONObject> teamListener;
    private volatile Consumer<String> answerListener;
    private volatile boolean answerDelivered;
    /** Background turns allow sub-agents much longer than an interactive turn. */
    private volatile boolean longRunning;
    private final List<BoardNote> board = new ArrayList<>();

    /** A note on the team's shared board for this turn. Result notes carry verified runtime origin. */
    public record BoardNote(
            String author,
            String text,
            boolean result,
            Integer botId,
            String modelKey,
            Long latencyMs,
            Long deliberationId,
            String sourceRole,
            String sourceTask,
            Long createdAtMillis) {
        public BoardNote(String author, String text, boolean result) {
            this(author, text, result, null, null, null, null, "GENERAL", null, System.currentTimeMillis());
        }

        public BoardNote(
                String author, String text, boolean result, Integer botId, String modelKey, Long latencyMs) {
            this(author, text, result, botId, modelKey, latencyMs, null, "SOLVER", null, System.currentTimeMillis());
        }

        public BoardNote(
                String author,
                String text,
                boolean result,
                Integer botId,
                String modelKey,
                Long latencyMs,
                Long createdAtMillis) {
            this(author, text, result, botId, modelKey, latencyMs, null, "SOLVER", null, createdAtMillis);
        }
    }

    public record EvidenceTrace(
            String traceId,
            String toolName,
            String input,
            String output) {}

    /** Maximum successful or attempted external searches for the whole quality-gated deliberation. */
    private static final int MAX_COLLABORATION_WEB_SEARCHES = 10;

    /** Notes kept on the board; older ones are dropped. */
    private static final int MAX_BOARD_NOTES = 30;

    public ChatToolContext(String userId) {
        this.userId = userId;
    }

    public String getUserId() {
        return userId;
    }

    /** The agent the user is chatting with (the team lead for expert calls); may be {@code null}. */
    private volatile Integer botId;

    public Integer getBotId() {
        return botId;
    }

    public void setBotId(Integer botId) {
        this.botId = botId;
    }

    /** Receives "tool started" notices so the client can show what the turn is waiting on. */
    public void setProgressListener(Consumer<JSONObject> progressListener) {
        this.progressListener = progressListener;
    }

    /** Pushes a progress notice to the client; it is not part of the saved trace. */
    public void emitProgress(JSONObject entry) {
        Consumer<JSONObject> listener = progressListener;
        if (listener != null && entry != null) {
            listener.accept(entry);
        }
    }

    /**
     * Receives expert-team progress events (start / partial output / finish of each sub-agent call).
     */
    public void setTeamListener(Consumer<JSONObject> teamListener) {
        this.teamListener = teamListener;
    }

    public void emitTeam(JSONObject event) {
        Consumer<JSONObject> listener = teamListener;
        if (listener != null && event != null) {
            listener.accept(event);
        }
    }

    /** Receives answer text that a 直接回复用户 expert streams as the turn's reply. */
    public void setAnswerListener(Consumer<String> answerListener) {
        this.answerListener = answerListener;
    }

    /** Streams reply text to the user on behalf of the lead (direct reply). */
    public void emitAnswer(String text) {
        Consumer<String> listener = answerListener;
        if (listener != null && text != null && !text.isEmpty()) {
            answerDelivered = true;
            listener.accept(text);
        }
    }

    /**
     * An expert's answer was streamed to the user as the reply, so its returned copy must not be sent
     * again.
     */
    public boolean isAnswerDelivered() {
        return answerDelivered;
    }

    public boolean isLongRunning() {
        return longRunning;
    }

    public void setLongRunning(boolean longRunning) {
        this.longRunning = longRunning;
    }

    public synchronized void beginIndependentCandidateCollection(Long deliberationId) {
        if (deliberationId != null) {
            if (!hasActiveCollaboration()) {
                collaborationExpertBotIds.clear();
                collaborationWebSearchCalls = 0;
            }
            independentDeliberationIds.add(deliberationId);
            critiqueDeliberationIds.remove(deliberationId);
        }
    }

    public synchronized void endIndependentCandidateCollection(Long deliberationId) {
        if (deliberationId != null) {
            independentDeliberationIds.remove(deliberationId);
            critiqueDeliberationIds.add(deliberationId);
        }
    }

    public synchronized void endCollaboration(Long deliberationId) {
        independentDeliberationIds.remove(deliberationId);
        critiqueDeliberationIds.remove(deliberationId);
        if (!hasActiveCollaboration()) {
            collaborationExpertBotIds.clear();
            collaborationWebSearchCalls = 0;
        }
    }

    public synchronized boolean isIndependentCandidateCollection() {
        return !independentDeliberationIds.isEmpty();
    }

    public synchronized boolean isCritiquePhase() {
        return independentDeliberationIds.isEmpty() && !critiqueDeliberationIds.isEmpty();
    }

    public synchronized boolean hasActiveCollaboration() {
        return !independentDeliberationIds.isEmpty() || !critiqueDeliberationIds.isEmpty();
    }

    /**
     * Marks an expert as attempted in the active collaboration. The model may see a timeout and try the
     * same expert again, but retries waste the finite turn budget and do not create an independent
     * candidate. Outside a collaboration, normal expert teams retain their existing repeat behavior.
     */
    public synchronized boolean claimCollaborationExpertCall(Integer expertBotId) {
        if (!hasActiveCollaboration() || expertBotId == null) {
            return true;
        }
        return collaborationExpertBotIds.add(expertBotId);
    }

    /** Reserves one bounded external-research operation for the active deliberation. */
    public synchronized boolean claimCollaborationWebSearch() {
        if (!hasActiveCollaboration()) {
            return true;
        }
        if (collaborationWebSearchCalls >= MAX_COLLABORATION_WEB_SEARCHES) {
            return false;
        }
        collaborationWebSearchCalls++;
        return true;
    }

    private synchronized Long activeDeliberationId() {
        if (!independentDeliberationIds.isEmpty()) {
            return independentDeliberationIds.iterator().next();
        }
        return critiqueDeliberationIds.isEmpty() ? null : critiqueDeliberationIds.iterator().next();
    }

    /** Adds a note to the shared board; {@code result} marks an expert's final answer. */
    public synchronized void postNote(String author, String text, boolean result) {
        postNote(new BoardNote(author, text, result));
    }

    public synchronized void postResultNote(
            String author, String text, Integer botId, String modelKey, long latencyMs) {
        postResultNote(author, text, botId, modelKey, latencyMs, null);
    }

    public synchronized void postResultNote(
            String author, String text, Integer botId, String modelKey, long latencyMs, String assignedTask) {
        String sourceRole = isIndependentCandidateCollection()
                ? "SOLVER"
                : (isCritiquePhase() && isCritiqueTask(assignedTask) ? "CRITIC" : "GENERAL");
        postNote(new BoardNote(
                author, text, true, botId, modelKey, latencyMs,
                activeDeliberationId(), sourceRole, assignedTask, System.currentTimeMillis()));
    }

    private boolean isCritiqueTask(String task) {
        if (task == null) {
            return false;
        }
        String normalized = task.toLowerCase();
        return normalized.contains("critique")
                || normalized.contains("counterexample")
                || normalized.contains("challenge")
                || normalized.contains("risk")
                || normalized.contains("批判")
                || normalized.contains("反方")
                || normalized.contains("反例")
                || normalized.contains("审查")
                || normalized.contains("风险");
    }

    private void postNote(BoardNote note) {
        if (note.text() == null || note.text().isBlank()) {
            return;
        }
        board.add(note);
        while (board.size() > MAX_BOARD_NOTES) {
            board.remove(0);
        }
    }

    public synchronized List<BoardNote> boardNotes() {
        return List.copyOf(board);
    }

    public void setDeadlineMillis(long deadlineMillis) {
        this.deadlineMillis = deadlineMillis;
    }

    /** Milliseconds left before the deadline (may be negative). */
    public long remainingMillis() {
        long deadline = deadlineMillis;
        return deadline == Long.MAX_VALUE ? Long.MAX_VALUE : deadline - System.currentTimeMillis();
    }

    /** Marks the turn as over (finished, stopped by the user, failed or timed out). Idempotent. */
    public void cancel() {
        cancelled = true;
        cancelSink.tryEmitValue(Boolean.TRUE);
    }

    public boolean isCancelled() {
        return cancelled;
    }

    /** Emits once {@link #cancel()} is called, also for late subscribers. */
    public Mono<Boolean> cancelSignal() {
        return cancelSink.asMono();
    }

    public synchronized void addTrace(JSONObject entry) {
        if (entry != null) {
            if (entry.getString("evidenceTraceId") == null) {
                entry.put("evidenceTraceId", UUID.randomUUID().toString());
            }
            traceEntries.add(entry);
        }
    }

    public synchronized List<JSONObject> traceEntries() {
        return List.copyOf(traceEntries);
    }

    public synchronized List<Map<String, Object>> evidenceCatalog() {
        return traceEntries.stream()
                .filter(this::isEligibleEvidenceTrace)
                .filter(entry -> !consumedEvidenceTraceIds.contains(entry.getString("evidenceTraceId")))
                .filter(entry -> !reservedEvidenceTraceIds.contains(entry.getString("evidenceTraceId")))
                .map(entry -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("traceId", entry.getString("evidenceTraceId"));
                    item.put("toolName", entry.getString("toolName"));
                    item.put("input", traceInput(entry));
                    item.put("output", traceOutput(entry));
                    return item;
                })
                .toList();
    }

    public synchronized EvidenceTrace findEvidenceTrace(String traceId, String toolName) {
        if (traceId == null
                || traceId.isBlank()
                || consumedEvidenceTraceIds.contains(traceId)
                || reservedEvidenceTraceIds.contains(traceId)) {
            return null;
        }
        return locateEvidenceTrace(traceId, toolName);
    }

    public synchronized EvidenceTrace reserveEvidenceTrace(String traceId, String toolName) {
        EvidenceTrace trace = findEvidenceTrace(traceId, toolName);
        if (trace != null) {
            reservedEvidenceTraceIds.add(traceId);
        }
        return trace;
    }

    public synchronized boolean commitEvidenceTrace(String traceId) {
        if (traceId == null || !reservedEvidenceTraceIds.remove(traceId)) {
            return false;
        }
        return consumedEvidenceTraceIds.add(traceId);
    }

    public synchronized void releaseEvidenceTrace(String traceId) {
        if (traceId != null) {
            reservedEvidenceTraceIds.remove(traceId);
        }
    }

    public synchronized EvidenceTrace consumeEvidenceTrace(String traceId, String toolName) {
        EvidenceTrace trace = reserveEvidenceTrace(traceId, toolName);
        if (trace != null) {
            commitEvidenceTrace(traceId);
        }
        return trace;
    }

    private EvidenceTrace locateEvidenceTrace(String traceId, String toolName) {
        for (JSONObject entry : traceEntries) {
            if (traceId.equals(entry.getString("evidenceTraceId"))
                    && toolName != null
                    && toolName.equals(entry.getString("toolName"))
                    && isEligibleEvidenceTrace(entry)) {
                return new EvidenceTrace(traceId, toolName, traceInput(entry), traceOutput(entry));
            }
        }
        return null;
    }

    public synchronized boolean hasSuccessfulTrace(String toolName) {
        return traceEntries.stream().anyMatch(entry -> toolName != null && toolName.equals(entry.getString("toolName")) && isSuccessfulTrace(entry));
    }

    private boolean isEligibleEvidenceTrace(JSONObject entry) {
        String toolName = entry.getString("toolName");
        return isSuccessfulTrace(entry)
                && toolName != null
                && !toolName.startsWith("personal_")
                && !toolName.startsWith("call_agent_")
                && !toolName.startsWith("team_board_");
    }

    private boolean isSuccessfulTrace(JSONObject entry) {
        return Boolean.TRUE.equals(entry.getBoolean("success"));
    }

    private String traceInput(JSONObject entry) {
        Object input = entry.containsKey("toolInput") ? entry.get("toolInput") : entry.get("arguments");
        return input == null ? "" : String.valueOf(input);
    }

    private String traceOutput(JSONObject entry) {
        Object output = entry.containsKey("toolOutput") ? entry.get("toolOutput") : entry.get("content");
        return output == null ? "" : String.valueOf(output);
    }

    /** Returns the collected entries and clears the buffer so the loop can emit them per round. */
    public synchronized List<JSONObject> drainTrace() {
        List<JSONObject> copy = new ArrayList<>(traceEntries);
        traceEntries.clear();
        return copy;
    }
}
