package ma.sinistrepro.policies.client;

import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

@Component
public class ClaimClientFallbackFactory implements FallbackFactory<ClaimClient> {

    @Override
    public ClaimClient create(Throwable cause) {
        return policyId -> {
            throw RemoteCallFailures.translate("service-sinistres", cause);
        };
    }
}
