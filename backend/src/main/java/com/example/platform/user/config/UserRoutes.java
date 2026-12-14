package com.example.platform.user.config;

import com.example.platform.common.web.ApiPaths;

public final class UserRoutes {
    public static final String SEGMENT = "${platform.api.modules.user:user}";
    private static final String ROOT = ApiPaths.ROOT + "/" + SEGMENT;
    public static final String H5 = ROOT + "/h5";
    public static final String ADMIN = ROOT + "/admin/users";
    public static final String AUTH_HEADER = "X-H5-Client";
    public static final String WEB_CLIENT = "web";

    private UserRoutes() {}
}
