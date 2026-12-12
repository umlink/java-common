package com.example.platform.chat.mapper;

import com.example.platform.chat.domain.ChatInputs.Model;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatInputs.Stored;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface ChatInputMapper {
    Model model(String id);
    List<Model> models();
    void saveModel(Model model);
    boolean otherProvider(@Param("session") String session, @Param("provider") String provider,
                          @Param("legacy") String legacy);
    Selection selection(String run);
    void selectModel(@Param("run") String run, @Param("m") Selection selection);
    int setFiles(@Param("message") String message, @Param("ids") String ids);
    void stage(Stored file);
    int publish(String id);
    int publishGenerated(@Param("id") String id, @Param("owner") String owner, @Param("session") String session);
    Stored available(@Param("id") String id, @Param("owner") String owner);
    List<Stored> historyFiles(@Param("session") String session, @Param("ids") List<String> ids);
    int bind(@Param("id") String id, @Param("owner") String owner, @Param("session") String session);
    List<Stored> expired();
    int markDeleting(String id);
    void removed(String id);
}
