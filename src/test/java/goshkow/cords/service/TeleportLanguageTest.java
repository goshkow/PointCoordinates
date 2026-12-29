package goshkow.cords.service;

import com.tchristofferson.configupdater.ConfigUpdater;
import goshkow.cords.CordsPlugin;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TeleportLanguageTest {
    @ParameterizedTest
    @ValueSource(strings = {"de_de", "en_us", "es_es", "fr_fr", "pt_br", "ru_ru", "zh_cn"})
    void olderFileKeepsItsCustomTextAndFindsNewMessagesInTheJar(String code, @TempDir Path data) throws IOException {
        Path languages = Files.createDirectory(data.resolve("languages"));
        Files.writeString(languages.resolve(code + ".yml"), "messages:\n  teleported: Custom\n");
        CordsPlugin plugin = mock(CordsPlugin.class);
        when(plugin.getDataFolder()).thenReturn(data.toFile());
        when(plugin.getResource(anyString())).thenAnswer(invocation ->
                getClass().getClassLoader().getResourceAsStream(invocation.getArgument(0)));
        // Simulate an existing custom language file that could not be updated on disk.
        try (var settings = mockStatic(CordsPlugin.class); var updater = mockStatic(ConfigUpdater.class)) {
            settings.when(CordsPlugin::getInstance).thenReturn(plugin);
            LanguagePack.load(code);
            assertEquals("Custom", LanguagePack.translate("messages.teleported"));
            assertFalse(LanguagePack.translate("messages.teleport_failed").isBlank());
            assertTrue(LanguagePack.translate("integrations.vault.refund_failed").contains("${amount}"));
        }
    }
}
