package cn.heartisland.common.persistence.fixture;

import cn.heartisland.common.persistence.entity.AuditableEntity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("test_auditable_record")
public class TestRecord extends AuditableEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String content;

    public TestRecord() {
    }

    public TestRecord(String content) {
        this.content = content;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
}
