import type { NextConfig } from "next";

const backendProxyUrl =
  process.env.BACKEND_PROXY_URL ??
  "http://localhost:8080";

const connectUrl =
  process.env.NEXT_PUBLIC_CONNECT_URL ||
  (process.env.NODE_ENV === "development"
    ? "http://localhost:5190"
    : "https://meet.sellspark.in");

const nextConfig: NextConfig = {
  output: "standalone",

  env: {
    NEXT_PUBLIC_CONNECT_URL: connectUrl,
  },

  async rewrites() {
    return [
      {
        source: "/api/:path*",
        destination: `${backendProxyUrl}/api/:path*`,
      },
      {
        // Generated OpenAPI UI is linked from Settings > Integrations > Feedback Requests.
        source: "/swagger-ui",
        destination: `${backendProxyUrl}/swagger-ui/index.html`,
      },
      {
        source: "/swagger-ui.html",
        destination: `${backendProxyUrl}/swagger-ui/index.html`,
      },
      {
        source: "/swagger-ui/:path*",
        destination: `${backendProxyUrl}/swagger-ui/:path*`,
      },
      {
        source: "/v3/api-docs",
        destination: `${backendProxyUrl}/v3/api-docs`,
      },
      {
        source: "/v3/api-docs.yaml",
        destination: `${backendProxyUrl}/v3/api-docs.yaml`,
      },
      {
        source: "/v3/api-docs/:path*",
        destination: `${backendProxyUrl}/v3/api-docs/:path*`,
      },
    ];
  },

  async redirects() {
    return [
      {
        // Backward compat: old published URLs /forms/<publicKey> → canonical /forms/public/<publicKey>
        source: "/forms/:publicKey",
        destination: "/forms/public/:publicKey",
        permanent: false,
      },
    ];
  },

  async headers() {
    return [
      {
        // Public forms are intentionally frameable for embedding on external sites
        source: "/forms/public/:path*",
        headers: [
          { key: "X-Frame-Options", value: "ALLOWALL" },
          { key: "Content-Security-Policy", value: "frame-ancestors *" },
          { key: "X-Robots-Tag", value: "noindex, nofollow" },
        ],
      },
      {
        // All other routes remain protected from framing (clickjacking defense)
        source: "/:path*",
        headers: [
          { key: "X-Frame-Options", value: "SAMEORIGIN" },
          { key: "Content-Security-Policy", value: "frame-ancestors 'self'" },
        ],
      },
    ];
  },
};

export default nextConfig;