package dev.jobradar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VocabularyTest {

    @Test
    void findsAProviderInsideACamelCaseName() {
        assertThat(Vocabulary.PROVIDERS.findIn("class SmartRecruitersBoardReader"))
                .containsExactly("smart recruiters");
    }

    @Test
    void findsAProviderInAConstantName() {
        assertThat(Vocabulary.PROVIDERS.findIn("GREENHOUSE_BOARD_TOKEN")).containsExactly("greenhouse");
    }

    @Test
    void findsAProviderInAHostName() {
        assertThat(Vocabulary.PROVIDERS.findIn("https://api.smartrecruiters.com/v1/companies"))
                .containsExactly("smartrecruiters");
    }

    @Test
    void doesNotFindAProviderInsideALongerWord() {
        assertThat(Vocabulary.PROVIDERS.findIn("leverage the cantilevered, teamtailored archive"))
                .isEmpty();
    }

    @Test
    void findsDomainWordsInEveryForm() {
        assertThat(Vocabulary.DOMAIN_WORDS.findIn("CompanyBoard lists vacancies; one skill, two skills"))
                .containsExactly("company", "vacancies", "skill", "skills");
    }

    @Test
    void doesNotFindADomainWordInsideALongerWord() {
        assertThat(Vocabulary.DOMAIN_WORDS.findIn("accompany the skillset")).isEmpty();
    }
}
