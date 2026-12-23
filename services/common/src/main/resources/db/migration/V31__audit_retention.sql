-- Preserve the statement guard for UPDATE/TRUNCATE. Only old rows may be deleted.
DROP TRIGGER admin_audit_append_only ON admin_audit;
CREATE TRIGGER admin_audit_append_only BEFORE UPDATE OR TRUNCATE ON admin_audit
    FOR EACH STATEMENT EXECUTE FUNCTION protect_admin_audit();
CREATE FUNCTION admin_audit_expiry() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.happened >= EXTRACT(EPOCH FROM (CURRENT_TIMESTAMP - INTERVAL '8760 hours')) * 1000 THEN
        RAISE EXCEPTION 'The administrative audit is append-only';
    END IF;
    RETURN OLD;
END
$$;
CREATE TRIGGER admin_audit_delete BEFORE DELETE ON admin_audit
    FOR EACH ROW EXECUTE FUNCTION admin_audit_expiry();
