package com.example.platform.admin.controller;

import com.example.platform.common.web.ApiPaths;

public final class AgentRoutes {
    public static final String SEGMENT = "${platform.api.modules.agent:agent}";
    public static final String ADMIN_AGENTS = ApiPaths.ROOT + "/" + SEGMENT + "/admin/agents";

    private AgentRoutes() {}
}
