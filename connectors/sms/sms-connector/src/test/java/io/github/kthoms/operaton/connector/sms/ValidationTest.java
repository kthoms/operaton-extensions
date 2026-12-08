/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Phone numbers, senders, references, message limits and provider configuration validation. */
class ValidationTest {

    @ParameterizedTest
    @ValueSource(strings = {"+1234567", "+491511234567", "+123456789012345"})
    void acceptsE164AtTheLengthBoundaries(String number) {
        assertThat(PhoneNumbers.requireE164(number, "to")).isEqualTo(number);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+123456", "+1234567890123456", "+0491511234567", "491511234567", "+49 151 1234567", ""})
    void rejectsWhatIsNotE164WithoutQuotingTheNumber(String number) {
        assertThatThrownBy(() -> PhoneNumbers.requireE164(number, "to"))
                .isInstanceOf(SmsException.class)
                .satisfies(e -> {
                    if (number.length() > 5) {
                        assertThat(e.getMessage()).doesNotContain(number);
                    }
                });
    }

    @Test
    void sendersAreE164OrAlphanumericUpToElevenCharacters() {
        assertThat(PhoneNumbers.requireSender("AcmeClinic", "from")).isEqualTo("AcmeClinic");
        assertThat(PhoneNumbers.requireSender("Acme Clinic", "from")).isEqualTo("Acme Clinic");
        assertThat(PhoneNumbers.requireSender("+15005550006", "from")).isEqualTo("+15005550006");
        assertThatThrownBy(() -> PhoneNumbers.requireSender("AcmeClinicXY", "from"))
                .isInstanceOf(SmsException.class);
        assertThatThrownBy(() -> PhoneNumbers.requireSender("12345", "from")).isInstanceOf(SmsException.class);
        assertThatThrownBy(() -> PhoneNumbers.requireSender("Acme-Clinic", "from"))
                .isInstanceOf(SmsException.class);
    }

    @Test
    void masksNumbersAloneAndInsideText() {
        assertThat(PhoneNumbers.mask("+4915112345678")).isEqualTo("+49*********78");
        assertThat(PhoneNumbers.mask("12345")).isEqualTo("*****");
        assertThat(PhoneNumbers.maskAll("The 'To' number +4915112345678 is invalid, code 21211"))
                .isEqualTo("The 'To' number +49*********78 is invalid, code 21211");
    }

    @Test
    void referencesRoundTripAndCarryTheirParts() {
        SmsReference reference = SmsReference.create("a1b2-c3", "SmsDeliveryStatus");
        SmsReference parsed = SmsReference.parse(reference.toString());
        assertThat(parsed).isEqualTo(reference);
        assertThat(parsed.processInstanceId()).isEqualTo("a1b2-c3");
        assertThat(SmsReference.parse("with:colon:Msg:0123456789abcdef").processInstanceId())
                .isEqualTo("with:colon");
        assertThatThrownBy(() -> SmsReference.parse("pi:Msg:XYZ")).isInstanceOf(SmsException.class);
        assertThatThrownBy(() -> SmsReference.parse("nothing")).isInstanceOf(SmsException.class);
        assertThatThrownBy(() -> SmsReference.parse(null)).isInstanceOf(SmsException.class);
    }

    @Test
    void statusMessageNamesAreLimitedToThirtyCharacters() {
        assertThat(SmsReference.requireMessageName("A".repeat(30))).hasSize(30);
        assertThatThrownBy(() -> SmsReference.requireMessageName("A".repeat(31)))
                .isInstanceOf(SmsException.class);
        assertThatThrownBy(() -> SmsReference.requireMessageName("Bad:Name")).isInstanceOf(SmsException.class);
        assertThatThrownBy(() -> SmsReference.requireMessageName("1st")).isInstanceOf(SmsException.class);
    }

    @Test
    void textMustBeOneToSixteenHundredCharacters() {
        assertThat(new SmsMessage(null, "+4915112345678", null, "x".repeat(1600), "S").text())
                .hasSize(1600);
        assertThatThrownBy(() -> new SmsMessage(null, "+4915112345678", null, "x".repeat(1601), "S"))
                .hasMessageContaining("1601 characters");
        assertThatThrownBy(() -> new SmsMessage(null, "+4915112345678", null, "  ", "S"))
                .hasMessageContaining("empty");
    }

    @Test
    void twilioConfigurationNeedsAccountCredentialsAndSender() {
        SmsProviderConfig config = new SmsProviderConfig();
        config.setProvider("twilio");
        assertThatThrownBy(() -> config.validate("t"))
                .hasMessageContaining("account-sid is required")
                .hasMessageContaining("auth-token (or api-key and api-secret) is required")
                .hasMessageContaining("from or messaging-service-sid is required");

        config.setAccountSid(TestProviders.TWILIO_ACCOUNT_SID);
        config.setApiKey("SK1");
        config.setApiSecret("s");
        config.setMessagingServiceSid("MG0123456789abcdef0123456789abcdef");
        config.validate("t");
        config.setCallbackUrl(URI.create("https://bpm.example.test/cb/t"));
        assertThatThrownBy(() -> config.validate("t")).hasMessageContaining("auth-token is required for twilio when");
    }

    @Test
    void vonageCallbacksNeedASignatureSecretOrAnExplicitOptOut() {
        SmsProviderConfig config = TestProviders.vonage("http://localhost:1");
        config.validate("v");
        config.setSignatureMethod("sha3");
        assertThatThrownBy(() -> config.validate("v")).hasMessageContaining("signature-method is required");
        config.setSignatureSecret(null);
        assertThatThrownBy(() -> config.validate("v")).hasMessageContaining("signature-secret (and signature-method)");
        config.setAllowUnsignedCallbacks(true);
        config.validate("v");
        config.setCallbackUrl(URI.create("https://bpm.example.test/" + "x".repeat(80)));
        assertThatThrownBy(() -> config.validate("v")).hasMessageContaining("100 characters");
    }

    @Test
    void gatewayConfigurationNeedsUrlSenderAndCallbackSecret() {
        SmsProviderConfig config = new SmsProviderConfig();
        config.setProvider("http");
        config.setCallbackUrl(URI.create("https://bpm.example.test/cb/g"));
        assertThatThrownBy(() -> config.validate("g"))
                .hasMessageContaining("url is required")
                .hasMessageContaining("from is required")
                .hasMessageContaining("callback-secret is required");
        config.setProvider("smpp");
        assertThatThrownBy(() -> config.validate("g")).hasMessageContaining("provider must be twilio, vonage or http");
    }

    @Test
    void registryResolvesTheDefaultAndRejectsUnknownNames() {
        SmsProviderRegistry single =
                new SmsProviderRegistry(Map.of("only", TestProviders.gateway("http://localhost:1")), null);
        assertThat(single.entry(null).name()).isEqualTo("only");
        assertThatThrownBy(() -> single.entry("other")).hasMessageContaining("Unknown SMS provider configuration");
        assertThatThrownBy(() -> new SmsProviderRegistry(Map.of(), null)).hasMessageContaining("No SMS provider");
        assertThatThrownBy(() ->
                        new SmsProviderRegistry(Map.of("only", TestProviders.gateway("http://localhost:1")), "missing"))
                .hasMessageContaining("default SMS provider configuration 'missing'");
        SmsProviderRegistry two = new SmsProviderRegistry(
                Map.of(
                        "a", TestProviders.gateway("http://localhost:1"),
                        "b", TestProviders.gateway("http://localhost:1")),
                null);
        assertThatThrownBy(() -> two.entry(null)).hasMessageContaining("no default-config");
    }

    @Test
    void urlsThatCarryCredentialsOrNumbersMustUseHttpsExceptOnLoopback() {
        SmsProviderConfig twilio = TestProviders.twilio("http://api.twilio.com");
        assertThatThrownBy(() -> twilio.validate("t")).hasMessageContaining("base-url must use https");
        twilio.setBaseUrl(URI.create("https://api.twilio.com"));
        twilio.setCallbackUrl(URI.create("http://bpm.example.test/operaton-sms/callbacks/t"));
        assertThatThrownBy(() -> twilio.validate("t")).hasMessageContaining("callback-url must use https");
        twilio.setCallbackUrl(URI.create("http://localhost:8080/operaton-sms/callbacks/t"));
        twilio.validate("t");

        SmsProviderConfig vonage = TestProviders.vonage("http://rest.nexmo.com");
        assertThatThrownBy(() -> vonage.validate("v")).hasMessageContaining("base-url must use https");
        vonage.setBaseUrl(URI.create("http://127.0.0.1:9999"));
        vonage.validate("v");

        SmsProviderConfig gateway = TestProviders.gateway("http://sms-gateway.example.test");
        assertThatThrownBy(() -> gateway.validate("g")).hasMessageContaining("url must use https");
        gateway.setUrl(URI.create("http://[::1]:9999/sms"));
        gateway.validate("g");
        gateway.setUrl(URI.create("ftp://sms-gateway.example.test/sms"));
        assertThatThrownBy(() -> gateway.validate("g")).hasMessageContaining("url must be an absolute https URL");
    }

    @Test
    void jobRetryCycleIsAPlainTimeCycle() {
        assertThat(SmsConnectorPlugin.parseRetryCycle("R5/PT1M").getRetries()).isEqualTo(5);
        assertThat(SmsConnectorPlugin.parseRetryCycle("PT1M,PT10M,PT1H").getRetries())
                .isEqualTo(4);
        assertThatThrownBy(() -> SmsConnectorPlugin.parseRetryCycle("${cycle}"))
                .hasMessageContaining("not an expression");
        assertThatThrownBy(() -> SmsConnectorPlugin.parseRetryCycle("R5/soon")).hasMessageContaining("not a valid");
        assertThatThrownBy(() -> SmsConnectorPlugin.parseRetryCycle("PT1M,later"))
                .hasMessageContaining("invalid interval 'later'");
        assertThatThrownBy(() -> SmsConnectorPlugin.parseRetryCycle(" ")).hasMessageContaining("must not be empty");
    }

    @Test
    void stringVariableLimitIsOneTo4000AndDefaults2000() {
        Map<String, SmsProviderConfig> gateway = Map.of("g", TestProviders.gateway("http://localhost:1"));
        assertThat(new SmsProviderRegistry(gateway, null).stringVariableLimit()).isEqualTo(2000);
        assertThat(new SmsProviderRegistry(gateway, null, 1).stringVariableLimit())
                .isEqualTo(1);
        assertThat(new SmsProviderRegistry(gateway, null, 4000).stringVariableLimit())
                .isEqualTo(4000);
        assertThatThrownBy(() -> new SmsProviderRegistry(gateway, null, 0))
                .hasMessageContaining("string-variable-limit of the SMS connector must be 1 to 4000, not 0");
        assertThatThrownBy(() -> new SmsProviderRegistry(gateway, null, 4001))
                .hasMessageContaining("must be 1 to 4000, not 4001");

        SmsConnectorPlugin plugin = new SmsConnectorPlugin();
        plugin.setProviders(gateway);
        plugin.setStringVariableLimit(4001);
        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .hasMessageContaining("not 4001");
        SmsConnectorPlugin raised = new SmsConnectorPlugin();
        raised.setProviders(gateway);
        raised.setStringVariableLimit(4000);
        raised.preInit(new StandaloneInMemProcessEngineConfiguration());
        assertThat(raised.getRegistry().stringVariableLimit()).isEqualTo(4000);

        SmsConnectorPlugin conflicting = new SmsConnectorPlugin(new SmsProviderRegistry(gateway, null));
        conflicting.setStringVariableLimit(4000);
        assertThatThrownBy(() -> conflicting.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .hasMessageContaining("set it on the registry");
    }
}
