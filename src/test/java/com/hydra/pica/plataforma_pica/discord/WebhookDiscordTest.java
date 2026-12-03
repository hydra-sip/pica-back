package com.hydra.pica.plataforma_pica.discord;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** La URL del webhook de Discord (PICA-369): es un secreto, así que fuera del organizador va enmascarada. */
class WebhookDiscordTest {

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource({
            "https://discord.com/api/webhooks/1234567890/aBc-DeF_ghij, https://discord.com/api/webhooks/…/••••ghij",
            "https://discord.com/api/webhooks/987/xy, https://discord.com/api/webhooks/…/••••xy"
    })
    void seMuestranSoloLosUltimosCuatroCaracteresDelToken(String url, String enmascarada) {
        assertThat(WebhookDiscord.enmascarar(url)).isEqualTo(enmascarada);
    }

    @Test
    void sinWebhookNoHayNadaQueMostrar() {
        assertThat(WebhookDiscord.enmascarar(null)).isNull();
    }

    @Test
    void laUrlDelDominioActualEsValida() {
        assertThat("https://discord.com/api/webhooks/1234567890/aBc-DeF_ghij").matches(WebhookDiscord.PATRON);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://discordapp.com/api/webhooks/1234567890/aBc-DeF_ghij",
            "https://discord.com/api/webhooks/abc/aBc-DeF_ghij",
            "https://discord.com/api/webhooks/1234567890/aBc/mas",
            "http://discord.com/api/webhooks/1234567890/aBc-DeF_ghij"
    })
    void otroDominioOFormatoNoEsUnWebhook(String url) {
        assertThat(url).doesNotMatch(WebhookDiscord.PATRON);
    }
}
