package cl.gremtech.backend.config;

import cl.gremtech.backend.multiempresa.MultiempresaProperties;
import cl.gremtech.backend.plan.PlanProperties;
import cl.gremtech.backend.seguridad.SeguridadProperties;
import cl.gremtech.backend.trabajador.TrabajadorProperties;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
@EnableConfigurationProperties({
        TrabajadorProperties.class,
        PlanProperties.class,
        MultiempresaProperties.class,
        SeguridadProperties.class
})
public class CacheConfig {

    @Bean
    public CacheManager cacheManager(TrabajadorProperties props) {
        CaffeineCacheManager cacheManager = new CaffeineCacheManager("qrPng", "qrGenericoPng", "planPlantillaVacia");
        cacheManager.setCaffeine(
                Caffeine.newBuilder()
                        .maximumSize(props.getQrCacheMaxSize())
                        .expireAfterAccess(Duration.ofMinutes(props.getQrCacheTtlMinutos()))
                        .recordStats()
        );
        return cacheManager;
    }
}
