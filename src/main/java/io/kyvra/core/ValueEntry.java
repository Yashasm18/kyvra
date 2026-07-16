package io.kyvra.core;

/**
 * A stored value plus its (optional) absolute expiry timestamp.
 *
 * <p>Mutable by design: {@code EXPIRE}/{@code PERSIST}/{@code APPEND} update
 * entries in place under the owning shard's lock, avoiding an allocation per
 * mutation. Instances must only ever be touched while that lock is held.</p>
 */
public final class ValueEntry {

    /** Sentinel meaning "never expires". */
    public static final long NO_EXPIRY = -1L;

    private String value;
    private long expireAtMillis;

    public ValueEntry(String value, long expireAtMillis) {
        this.value = value;
        this.expireAtMillis = expireAtMillis;
    }

    public String value()             { return value; }
    public long expireAtMillis()      { return expireAtMillis; }
    public boolean hasExpiry()        { return expireAtMillis != NO_EXPIRY; }

    public void setValue(String v)    { this.value = v; }
    public void setExpireAt(long ts)  { this.expireAtMillis = ts; }
    public void clearExpiry()         { this.expireAtMillis = NO_EXPIRY; }

    public boolean isExpired(long nowMillis) {
        return expireAtMillis != NO_EXPIRY && nowMillis >= expireAtMillis;
    }
}
