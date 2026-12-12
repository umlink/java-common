package com.example.platform.chat.mapper;

import com.example.platform.chat.domain.ChatState.ActiveRun;
import com.example.platform.chat.domain.ChatState.Message;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.domain.ChatState.Session;
import com.example.platform.chat.domain.ChatState.SessionItem;
import com.example.platform.chat.domain.ChatState.Turn;
import com.example.platform.chat.domain.ChatState.View;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface ChatMapper {
    LocalDateTime databaseNow();
    int insertSession(@Param("id") String id, @Param("owner") String owner, @Param("title") String title);
    Session session(@Param("id") String id, @Param("owner") String owner);
    Session lockSession(@Param("id") String id, @Param("owner") String owner);
    List<SessionItem> listSessions(@Param("owner") String owner, @Param("before") LocalDateTime before,
                                   @Param("id") String id, @Param("limit") int limit);
    List<Message> history(@Param("session") String session, @Param("before") long before, @Param("limit") int limit);
    Message message(@Param("id") String id);
    ActiveRun activeRun(@Param("id") String id);
    Run request(@Param("session") String session, @Param("key") String key, @Param("lock") boolean lock);
    Run run(@Param("id") String id);
    Run lockRun(@Param("id") String id);
    View view(@Param("id") String id, @Param("owner") String owner);
    int insertMessage(@Param("id") String id, @Param("session") String session, @Param("seq") long seq,
                      @Param("role") String role, @Param("text") String text);
    int insertRun(@Param("id") String id, @Param("session") String session, @Param("user") String user,
                  @Param("assistant") String assistant, @Param("key") String key, @Param("hash") String hash,
                  @Param("queueSeconds") int queueSeconds);
    int occupy(@Param("id") String id, @Param("run") String run, @Param("nextSeq") long nextSeq);
    int claim(@Param("id") String id, @Param("instance") String instance, @Param("lease") LocalDateTime lease,
              @Param("deadline") LocalDateTime deadline, @Param("now") LocalDateTime now);
    int renew(@Param("id") String id, @Param("instance") String instance, @Param("lease") LocalDateTime lease,
              @Param("now") LocalDateTime now);
    int progress(@Param("id") String id, @Param("seq") long seq, @Param("mode") String mode);
    int saveBody(@Param("id") String id, @Param("text") String text);
    int finish(@Param("id") String id, @Param("status") String status, @Param("error") String error,
               @Param("seq") long seq, @Param("usage") Integer usage, @Param("providerId") String providerId);
    int release(@Param("session") String session, @Param("run") String run);
    List<String> expiredPending(@Param("limit") int limit);
    List<String> expiredRunning(@Param("limit") int limit);
    List<Turn> completedTurns(@Param("session") String session, @Param("before") long before,
                              @Param("limit") int limit);
}
