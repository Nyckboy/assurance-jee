package ma.sinistrepro.policies.client;

import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

@Component
public class IndemnityClientFallbackFactory implements FallbackFactory<IndemnityClient> {

    @Override
    public IndemnityClient create(Throwable cause) {
        return claimIds -> {
            throw RemoteCallFailures.translate("service-indemnites", cause);
        };
    }
}
