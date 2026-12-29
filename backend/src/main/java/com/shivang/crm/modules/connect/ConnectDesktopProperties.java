package com.shivang.crm.modules.connect;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "connect.desktop")
public class ConnectDesktopProperties {
    private boolean enabled;
    private String baseUrl = "https://meet.sellspark.in";
    private String credential;
    private long connectTimeoutMs = 5000;
    private long readTimeoutMs = 15000;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getCredential() { return credential; }
    public void setCredential(String credential) { this.credential = credential; }
    public long getConnectTimeoutMs() { return connectTimeoutMs; }
    public void setConnectTimeoutMs(long v) { this.connectTimeoutMs = v; }
    public long getReadTimeoutMs() { return readTimeoutMs; }
    public void setReadTimeoutMs(long v) { this.readTimeoutMs = v; }

    public boolean configured() {
        return enabled && baseUrl != null && !baseUrl.isBlank()
                && credential != null && !credential.isBlank();
    }
}
