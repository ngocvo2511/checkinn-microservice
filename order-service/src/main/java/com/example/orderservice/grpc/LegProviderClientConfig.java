package com.example.orderservice.grpc;

import com.example.orderservice.domain.LegType;
import com.example.orderservice.security.OrderServiceTokenProvider;
import io.grpc.Channel;
import net.devh.boot.grpc.client.channelfactory.GrpcChannelFactory;
import net.devh.boot.grpc.client.nameresolver.NameResolverRegistration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.EnumMap;
import java.util.Map;

@Configuration
public class LegProviderClientConfig {

    /**
     * Channels are configured under grpc.client.&lt;provider service name&gt;.* like the other gRPC clients.
     * The starter registers its discovery:/// resolver only when the NameResolverRegistration bean is created, which
     * nothing but the @GrpcClient injector forces; requiring it here keeps eager createChannel from failing.
     */
    @Bean
    public LegProviderClients legProviderClients(NameResolverRegistration nameResolvers, GrpcChannelFactory channelFactory,
                                                 OrderServiceTokenProvider tokens, LegProviderProperties properties,
                                                 com.example.orderservice.resilience.CircuitBreakers breakers) {
        Map<LegType, Channel> channels = new EnumMap<>(LegType.class);
        for (LegType type : LegType.values()) {
            channels.put(type, channelFactory.createChannel(LegProviderClients.serviceName(type)));
        }
        return new LegProviderClients(channels, tokens, properties.deadline(), breakers);
    }
}
