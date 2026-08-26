package com.natsu.lightbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;

class LightBoxApplicationTests {

    @Test
    void applicationClassShouldExist() {
        assertThat(LightBoxApplication.class).isNotNull();
    }

    @Test
    void allMultiConstructorSpringBeansMustHaveAutowiredAnnotation() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner =
            new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class));

        List<String> invalidBeans = new ArrayList<>();

        for (BeanDefinition bd : scanner.findCandidateComponents("com.natsu.lightbox")) {
            Class<?> clazz = Class.forName(bd.getBeanClassName());
            Constructor<?>[] constructors = clazz.getConstructors();
            if (constructors.length > 1) {
                int autowiredCount = 0;
                for (Constructor<?> constructor : constructors) {
                    if (constructor.isAnnotationPresent(Autowired.class)) {
                        autowiredCount++;
                    }
                }
                if (autowiredCount != 1) {
                    invalidBeans.add(clazz.getName() + " has " + constructors.length
                        + " public constructors but " + autowiredCount + " have @Autowired");
                }
            }
        }

        assertThat(invalidBeans).isEmpty();
    }
}

