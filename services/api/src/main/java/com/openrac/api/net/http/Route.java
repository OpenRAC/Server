package com.openrac.api.net.http;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * One operation of the API: its method and path, who may call it, what the audit calls it and what
 * answers it. Controllers declare theirs, and the router enforces them.
 */

public final class Route {
    private final HttpMethod method;
    private final PathTemplate path;
    private final Access access;
    private final String action;
    private final Role.Permission permission;
    private final Set<String> filters;
    private final Set<String> structures;
    private final boolean regional;
    private final boolean serialized;
    private final boolean fromWebsite;
    private final boolean passive;
    private final RoutePreparation preparation;
    private final RouteHandler handler;
    private final List<Consumer<AuditRecord>> effects;

    /**
     * @param builder The finished declaration.
     */

    private Route(Builder builder) {
        method = builder.method;
        path = new PathTemplate(builder.path);
        access = builder.access;
        action = builder.action;
        permission = builder.permission;
        filters = builder.filters;
        structures = builder.structures;
        regional = builder.regional;
        serialized = builder.serialized;
        fromWebsite = builder.fromWebsite;
        passive = builder.passive;
        preparation = builder.preparation;
        handler = builder.handler;
        effects = builder.effects;
    }

    /**
     * Stands in for a path no controller claims, so it authenticates like its neighbours.
     * @param method The verb.
     * @param access What the caller must present.
     * @return A route without an answer.
     */

    static Route unknown(HttpMethod method, Access access) {
        return new Route(new Builder(method, "", access, ""));
    }

    /**
     * Starts a declaration.
     * @param method The verb.
     * @param path The path, such as /v1/bans/{ban}.
     * @param access What the caller must present.
     * @param action The audit's name for it.
     * @return The declaration, finished by handle or prepare.
     */

    public static Builder of(HttpMethod method, String path, Access access, String action) {
        return new Builder(method, path, access, action);
    }

    /**
     * Starts the declaration of a staff operation.
     * @param method The verb.
     * @param path The path, such as /v1/bans/{ban}.
     * @param action The audit's name for it.
     * @return The declaration, finished by handle or prepare.
     */

    public static Builder staff(HttpMethod method, String path, String action) {
        return of(method, path, Access.STAFF, action);
    }

    /**
     * @return Whether a controller answers it.
     */

    boolean isKnown() {
        return handler != null || preparation != null;
    }

    /**
     * @return Whether calling it changes something, which the audit always records.
     */

    public boolean isMutation() {
        return !method.equals(HttpMethod.GET);
    }

    /**
     * @return Whether staff appointed to some servers only may use it.
     */

    public boolean isRegional() {
        return regional;
    }

    /**
     * @return Whether its transaction starts by taking the staff write lock.
     */

    boolean isSerialized() {
        return serialized;
    }

    /**
     * @return Whether the call must come from the website's own origin.
     */

    boolean isFromWebsite() {
        return fromWebsite;
    }

    /**
     * @return Whether calling it leaves the session's idle deadline alone.
     */

    boolean isPassive() {
        return passive;
    }

    /**
     * @return The verb.
     */

    public HttpMethod getMethod() {
        return method;
    }

    PathTemplate getPath() {
        return path;
    }

    /**
     * @return The path with a bare {} per parameter.
     */

    public String getShape() {
        return path.getShape();
    }

    /**
     * @return What the caller must present.
     */

    public Access getAccess() {
        return access;
    }

    /**
     * @return The audit's name for it, which a handler may refine.
     */

    public String getAction() {
        return action;
    }

    /**
     * @return What the staff role must allow, or null when any role will do.
     */

    public Role.Permission getPermission() {
        return permission;
    }

    /**
     * @return The query filters it takes besides cursor and limit.
     */

    Set<String> getFilters() {
        return filters;
    }

    /**
     * @return The body fields that may hold a list or an object.
     */

    Set<String> getStructures() {
        return structures;
    }

    /**
     * @return The work before the transaction, or null.
     */

    RoutePreparation getPreparation() {
        return preparation;
    }

    /**
     * @return What answers it, or null when the preparation decides.
     */

    RouteHandler getHandler() {
        return handler;
    }

    /**
     * @return What follows once the change is committed, in order.
     */

    List<Consumer<AuditRecord>> getEffects() {
        return effects;
    }

    /**
     * A declaration in progress. Changes take the staff write lock, and website changes check the
     * origin, unless told otherwise.
     */

    public static final class Builder {
        private final HttpMethod method;
        private final String path;
        private final Access access;
        private final String action;
        private Role.Permission permission;
        private Set<String> filters = Set.of();
        private Set<String> structures = Set.of();
        private boolean regional;
        private boolean serialized;
        private boolean fromWebsite;
        private boolean passive;
        private RoutePreparation preparation;
        private RouteHandler handler;
        private List<Consumer<AuditRecord>> effects = List.of();

        /**
         * @param method The verb.
         * @param path The path template.
         * @param access What the caller must present.
         * @param action The audit's name for it.
         */

        private Builder(HttpMethod method, String path, Access access, String action) {
            this.method = method;
            this.path = path;
            this.access = access;
            this.action = action;
            boolean mutation = !method.equals(HttpMethod.GET);
            serialized = mutation && !access.isWebsite();
            fromWebsite = mutation && access.isWebsite();
        }

        /**
         * @param permission What the staff role must allow.
         * @return This declaration.
         */

        public Builder requires(Role.Permission permission) {
            this.permission = permission;
            return this;
        }

        /**
         * @param names Query filters it takes besides cursor and limit.
         * @return This declaration.
         */

        public Builder filters(String... names) {
            filters = Set.of(names);
            return this;
        }

        /**
         * @param names Body fields that may hold a list or an object.
         * @return This declaration.
         */

        public Builder structures(String... names) {
            structures = Set.of(names);
            return this;
        }

        /**
         * Opens it to staff appointed to some servers only.
         * @return This declaration.
         */

        public Builder regional() {
            regional = true;
            return this;
        }

        /**
         * Takes the staff write lock before anything else in the transaction.
         * @return This declaration.
         */

        public Builder serialized() {
            serialized = true;
            return this;
        }

        /**
         * Checks the website's origin even on a read.
         * @return This declaration.
         */

        public Builder fromWebsite() {
            fromWebsite = true;
            return this;
        }

        /**
         * Leaves the session's idle deadline alone.
         * @return This declaration.
         */

        public Builder passive() {
            passive = true;
            return this;
        }

        /**
         * @param effects What follows once the change is committed, in order.
         * @return This declaration.
         */

        @SafeVarargs
        public final Builder then(Consumer<AuditRecord>... effects) {
            this.effects = List.of(effects);
            return this;
        }

        /**
         * @param handler Answers it inside the transaction.
         * @return The finished route.
         */

        public Route handle(RouteHandler handler) {
            this.handler = handler;
            return new Route(this);
        }

        /**
         * @param preparation Works before the transaction and returns the rest.
         * @return The finished route.
         */

        public Route prepare(RoutePreparation preparation) {
            this.preparation = preparation;
            return new Route(this);
        }
    }
}
