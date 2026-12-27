package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

final class SandboxHttp {
    static final OkHttpClient CLIENT = new OkHttpClient.Builder().followRedirects(false)
            .followSslRedirects(false).retryOnConnectionFailure(false).callTimeout(8, TimeUnit.SECONDS).build();

    private SandboxHttp() {}

    static void test(String url, String header, String value) throws IOException {
        var request = new Request.Builder().url(url).header(header, value).build();
        try (var response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful()) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_FAILED);
        }
    }
}
