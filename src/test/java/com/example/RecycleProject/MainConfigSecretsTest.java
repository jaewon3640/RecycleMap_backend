package com.example.RecycleProject;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.FileSystemResource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 운영 설정(src/main/resources/application.yaml)에 비밀값이 커밋되지 않았는지,
 * 환경 변수가 없을 때 기본값 없이 실패하는지 확인한다.
 * (테스트 classpath 에서는 test 용 application.yaml 이 가려지므로 파일 경로로 직접 읽는다.)
 */
class MainConfigSecretsTest {

    private MutablePropertySources mainConfigSources() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("main-application", new FileSystemResource("src/main/resources/application.yaml"));
        MutablePropertySources propertySources = new MutablePropertySources();
        sources.forEach(propertySources::addLast);
        return propertySources;
    }

    private PropertySourcesPropertyResolver mainConfigResolver() throws Exception {
        return new PropertySourcesPropertyResolver(mainConfigSources());
    }

    private String raw(MutablePropertySources sources, String key) {
        for (PropertySource<?> source : sources) {
            Object value = source.getProperty(key);
            if (value != null) {
                return value.toString();
            }
        }
        return null;
    }

    @Test
    void secretsAreEnvironmentPlaceholdersOnly() throws Exception {
        MutablePropertySources sources = mainConfigSources();

        assertThat(raw(sources, "jwt.secret")).isEqualTo("${JWT_SECRET}");
        assertThat(raw(sources, "spring.datasource.username")).isEqualTo("${SPRING_DATASOURCE_USERNAME}");
        assertThat(raw(sources, "spring.datasource.password")).isEqualTo("${SPRING_DATASOURCE_PASSWORD}");
    }

    @Test
    void missingEnvironmentVariablesFailWithoutDefault() throws Exception {
        PropertySourcesPropertyResolver resolver = mainConfigResolver();

        assertThatThrownBy(() -> resolver.getRequiredProperty("jwt.secret"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JWT_SECRET");
        assertThatThrownBy(() -> resolver.getRequiredProperty("spring.datasource.password"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SPRING_DATASOURCE_PASSWORD");
    }
}
