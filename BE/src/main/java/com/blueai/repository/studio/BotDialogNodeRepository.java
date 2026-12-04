package com.blueai.repository.studio;

import com.blueai.model.studio.BotDialogNode;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BotDialogNodeRepository extends JpaRepository<BotDialogNode, String> {
    List<BotDialogNode> findByBot_IdOrderByPriorityAsc(String botId);
    void deleteByBot_Id(String botId);
}
