package net.risingworld.api.events.general;

import java.util.HashMap;
import java.util.Map;
import net.risingworld.api.events.Event;

/** In-memory stand-in for the JNI-backed HTTP event. Used only by publication tests. */
public final class HttpRequestEvent extends Event {
    public enum HttpMethod { GET, POST, PUT, PATCH, DELETE, OPTIONS, HEAD }

    private final HttpMethod method;
    private final Map<String, String> query;
    private final Map<String, String> headers;
    public final Map<String, String> responseHeaders = new HashMap<>();
    public int responseCode;
    public String contentType;
    public byte[] responseBody;

    public HttpRequestEvent(HttpMethod method, Map<String, String> query, Map<String, String> headers) {
        this.method = method;
        this.query = query;
        this.headers = headers;
    }

    public String path;
    public String getPath() { return path; }
    public HttpMethod getMethod() { return method; }
    public Map<String, String> getQueryParameters() { return query; }
    public String getHeader(String name) { return headers.get(name); }
    public void setResponseCode(int code) { responseCode = code; }
    public void setContentType(String type) { contentType = type; }
    public void setResponseHeader(String name, String value) { responseHeaders.put(name, value); }
    public void setResponseBody(byte[] body) { responseBody = body; }
}
