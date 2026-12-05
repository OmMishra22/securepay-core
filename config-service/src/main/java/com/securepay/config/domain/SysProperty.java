package com.securepay.config.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "sys_properties")
public class SysProperty {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String module;
    @Column(name = "prop_key")
    private String key;
    @Column(name = "prop_value")
    private String value;
    @Enumerated(EnumType.STRING)
    private ValueType valueType;
    private BigDecimal minValue;
    private BigDecimal maxValue;
    private String description;
    private long version;
    private String updatedBy;
    private Instant updatedAt;

    protected SysProperty() {
    }

    public Long getId() { return id; }
    public String getModule() { return module; }
    public String getKey() { return key; }
    public String getValue() { return value; }
    public ValueType getValueType() { return valueType; }
    public BigDecimal getMinValue() { return minValue; }
    public BigDecimal getMaxValue() { return maxValue; }
    public String getDescription() { return description; }
    public long getVersion() { return version; }
    public String getUpdatedBy() { return updatedBy; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void apply(String newValue, String by) {
        this.value = newValue;
        this.version++;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }
}
