package cn.heartisland.common.persistence.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

public abstract class AuditableEntity {
    @TableField(fill = FieldFill.INSERT)
    private Long createdBy;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Long updatedBy;
    @TableField(fill = FieldFill.INSERT)
    private Instant createdAt;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Instant updatedAt;
    @TableField(fill = FieldFill.INSERT)
    private String createdTraceId;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updatedTraceId;
    @TableLogic
    @TableField(fill = FieldFill.INSERT)
    private Boolean deleted;
    @Version
    @TableField(fill = FieldFill.INSERT)
    private Long version;

    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public String getCreatedTraceId() { return createdTraceId; }
    public void setCreatedTraceId(String createdTraceId) { this.createdTraceId = createdTraceId; }
    public String getUpdatedTraceId() { return updatedTraceId; }
    public void setUpdatedTraceId(String updatedTraceId) { this.updatedTraceId = updatedTraceId; }
    public Boolean getDeleted() { return deleted; }
    public void setDeleted(Boolean deleted) { this.deleted = deleted; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
