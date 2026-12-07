package com.echocyan.qimu.framework.projection;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 搜索重建只排空内容写入，计数读取和公开搜索继续工作。 */
@Component
@RequiredArgsConstructor
public class ContentWriteGate {
    private final JdbcTemplate jdbc;
    public void enter(){lock("FOR SHARE");}
    public void exclusive(){lock("FOR UPDATE");}
    private void lock(String clause) {
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("内容维护边界需要事务");
        jdbc.queryForObject("SELECT id FROM content_write_control WHERE id=1 "+clause,Integer.class);
    }
}
