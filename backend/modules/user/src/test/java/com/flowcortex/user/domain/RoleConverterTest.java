package com.flowcortex.user.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RoleConverterTest {

    private final RoleConverter converter = new RoleConverter();

    @Test
    void convertsRoleToDatabaseColumnAndNull() {
        assertThat(converter.convertToDatabaseColumn(Role.ADMIN)).isEqualTo("ADMIN");
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
    }

    @Test
    void convertsCodeToEntityAttributeAndNull() {
        assertThat(converter.convertToEntityAttribute("MEMBER")).isSameAs(Role.MEMBER);
        assertThat(converter.convertToEntityAttribute(null)).isNull();
    }
}
