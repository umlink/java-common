package com.example.platform.user.config;

import com.example.platform.user.mapper.H5UserMapper;
import java.io.IOException;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ResourceLoader;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@Configuration(proxyBeanMethods = false)
@Profile(H5AuthSettings.PROFILE)
@EnableConfigurationProperties(H5AuthSettings.class)
@MapperScan(basePackageClasses = H5UserMapper.class)
public class H5AuthConfiguration {
    @Bean
    BCryptPasswordEncoder h5PasswordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    H5TokenIssuer h5TokenIssuer(H5AuthSettings settings, ResourceLoader loader) throws IOException {
        try (var privateStream = loader.getResource(settings.privateKey()).getInputStream();
             var publicStream = loader.getResource(settings.publicKey()).getInputStream()) {
            return new H5TokenIssuer(settings, RsaKeyConverters.pkcs8().convert(privateStream),
                    RsaKeyConverters.x509().convert(publicStream));
        }
    }
}
