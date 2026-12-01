package com.arthenica.differentic;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

@SpringBootTest
class DifferenticApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoadsWithoutApplicationDatabase() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
    }
}
