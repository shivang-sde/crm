package com.shivang.crm.modules.connect;

import java.time.Instant;

public record CrmSignedConnectHandoffToken(String token, Instant expiresAt, String tokenId) {
}
