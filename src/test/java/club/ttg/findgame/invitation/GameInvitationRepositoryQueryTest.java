package club.ttg.findgame.invitation;

import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import static org.assertj.core.api.Assertions.assertThat;

/** Проверяет разбор запросов репозитория приглашений без подключения к рабочей базе. */
class GameInvitationRepositoryQueryTest {

    @Test
    void repositoryQueriesCompile() {
        Configuration configuration = new Configuration()
                .addAnnotatedClass(GameInvitation.class)
                .setProperty("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .setProperty("hibernate.boot.allow_jdbc_metadata_access", "false")
                .setProperty("hibernate.hbm2ddl.auto", "none");

        try (var sessionFactory = configuration.buildSessionFactory();
             var session = sessionFactory.openSession()) {
            assertThat(new JpaRepositoryFactory(session).getRepository(GameInvitationRepository.class))
                    .isNotNull();
        }
    }
}
