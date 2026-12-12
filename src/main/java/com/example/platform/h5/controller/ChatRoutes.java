package com.example.platform.h5.controller;

import com.example.platform.common.web.ApiPaths;

public final class ChatRoutes {
    public static final String SEGMENT = "${platform.api.modules.chat:chat}";
    public static final String ROOT = ApiPaths.ROOT + "/" + SEGMENT + "/h5";

    private ChatRoutes() {}
}
