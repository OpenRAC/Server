-- Request ids expire separately. No audit statement may discard operator history.
DROP TRIGGER admin_audit_delete ON admin_audit;
CREATE TRIGGER admin_audit_delete BEFORE DELETE ON admin_audit
    FOR EACH STATEMENT EXECUTE FUNCTION protect_admin_audit();
