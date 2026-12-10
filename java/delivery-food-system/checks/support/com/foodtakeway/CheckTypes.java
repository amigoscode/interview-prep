package com.foodtakeway;

import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.TypeFilter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Finds classes under com.foodtakeway wherever they live, so a moved class is still found. */
public final class CheckTypes {

    private static final String BASE_PACKAGE = "com.foodtakeway";

    private CheckTypes() {
    }

    public static List<Class<?>> mongoDocuments() {
        return scan(new AnnotationTypeFilter(Document.class));
    }

    public static List<Class<?>> named(String simpleName) {
        TypeFilter bySimpleName = (reader, factory) -> {
            String className = reader.getClassMetadata().getClassName();
            int start = Math.max(className.lastIndexOf('.'), className.lastIndexOf('$')) + 1;
            return className.substring(start).equals(simpleName);
        };
        return scan(bySimpleName);
    }

    /** Every instance field is private and readable through a public accessor. */
    public static void assertEncapsulated(Class<?> type) {
        List<Field> fields = instanceFields(type);
        assertThat(fields).as("%s has fields", type.getName()).isNotEmpty();
        for (Field field : fields) {
            assertThat(Modifier.isPrivate(field.getModifiers()))
                    .as("%s.%s is private", type.getSimpleName(), field.getName()).isTrue();
            assertThat(hasAccessor(type, field))
                    .as("%s.%s has a public getter (get%s(), is%s() or %s())", type.getSimpleName(), field.getName(),
                            StringUtils.capitalize(field.getName()), StringUtils.capitalize(field.getName()), field.getName())
                    .isTrue();
        }
    }

    public static boolean hasIdField(Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (MergedAnnotations.from(field).isPresent(Id.class)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<Field> instanceFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            Arrays.stream(c.getDeclaredFields())
                    .filter(field -> !Modifier.isStatic(field.getModifiers()) && !field.isSynthetic())
                    .forEach(fields::add);
        }
        return fields;
    }

    private static boolean hasAccessor(Class<?> type, Field field) {
        String capitalized = StringUtils.capitalize(field.getName());
        Set<String> names = Set.of("get" + capitalized, "is" + capitalized, field.getName());
        for (Method method : type.getMethods()) {
            if (names.contains(method.getName()) && method.getParameterCount() == 0
                    && method.getReturnType() != void.class) {
                return true;
            }
        }
        return false;
    }

    private static List<Class<?>> scan(TypeFilter filter) {
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition beanDefinition) {
                return true;
            }
        };
        scanner.addIncludeFilter(filter);
        List<Class<?>> types = new ArrayList<>();
        for (BeanDefinition definition : scanner.findCandidateComponents(BASE_PACKAGE)) {
            try {
                types.add(ClassUtils.forName(definition.getBeanClassName(), CheckTypes.class.getClassLoader()));
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }
        return types;
    }
}
