package com.example.platform.chat.service.session;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatState.History;
import com.example.platform.chat.domain.ChatState.Message;
import com.example.platform.chat.domain.ChatState.SessionItem;
import com.example.platform.chat.domain.ChatState.SessionPage;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.example.platform.chat.mapper.ChatMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatSessionService {
    private final ChatMapper mapper;

    private final ChatInputMapper inputs;

    public ChatSessionService(ChatMapper mapper, ChatInputMapper inputs) {
        this.inputs = inputs;
        this.mapper = mapper;
    }

    @Transactional(timeout = 3)
    public SessionItem create(String owner, String title) {
        String value = title == null ? "" : title;
        validateTitle(value);
        String id = ChatIdentity.id();
        mapper.insertSession(id, owner, value);
        var session = mapper.session(id, owner);
        return new SessionItem(id, value, session.createdAt(), session.updatedAt());
    }

    private static void validateTitle(String value) {
        if (value.codePointCount(0, value.length()) > ChatSettings.MAX_TITLE_CODE_POINTS
                || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
    }

    @Transactional(timeout = 3)
    public SessionItem rename(String owner, String id, String title) {
        if (title == null || title.isBlank()) throw new ChatFailure(ChatError.INVALID_INPUT);
        validateTitle(title);
        var session = mapper.lockSession(id, owner);
        if (session == null) throw new ChatFailure(ChatError.NOT_FOUND);
        mapper.renameSession(id, title.strip());
        return new SessionItem(id, title.strip(), session.createdAt(), session.updatedAt());
    }

    @Transactional(timeout = 3)
    public void hide(String owner, String id) {
        var session = mapper.lockSession(id, owner);
        if (session == null) {
            if (mapper.isDeleted(id, owner)) return;
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        if (session.activeRunId() != null) throw new ChatFailure(ChatError.SESSION_BUSY);
        mapper.hideSession(id);
    }

    public SessionPage list(String owner, LocalDateTime before, String id, int limit) {
        pageSize(limit);
        if ((before != null || id != null) && (before == null || !ChatIdentity.validId(id))) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        var rows = mapper.listSessions(owner, before, id, limit + 1);
        var result = List.copyOf(rows.subList(0, Math.min(rows.size(), limit)));
        var last = rows.size() > limit ? result.getLast() : null;
        return new SessionPage(result, last == null ? null : last.updatedAt(), last == null ? null : last.id());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 3)
    public History history(String owner, String sessionId, Long before, int limit) {
        pageSize(limit);
        if (before != null && before < 1) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        var session = mapper.session(sessionId, owner);
        if (session == null) {
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        var rows = mapper.history(sessionId, before == null ? Long.MAX_VALUE : before, limit + 1);
        var page = new ArrayList<Message>(rows.subList(0, Math.min(rows.size(), limit)));
        Collections.reverse(page);
        Long cursor = rows.size() > limit ? page.getFirst().messageSeq() : null;
        // The page and the active run use the same primary-database snapshot.
        var active = session.activeRunId() == null ? null : mapper.activeRun(session.activeRunId());
        var ids = page.stream().flatMap(m -> ChatInputs.ids(m.attachmentIds()).stream()).distinct().toList();
        var files = new java.util.HashMap<String, ChatInputs.FileInfo>();
        if (!ids.isEmpty()) {
            inputs.historyFiles(sessionId, ids).forEach(file -> files.put(file.id(), file.info()));
        }
        return new History(List.copyOf(page), cursor, active, files);
    }

    private static void pageSize(int limit) {
        if (limit < 1 || limit > ChatSettings.MAX_PAGE) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
    }
}
