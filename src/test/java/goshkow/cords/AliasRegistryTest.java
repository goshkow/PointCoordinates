package goshkow.cords;

import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AliasRegistryTest {
    private static final String NAMESPACE = "pointcoordinates";
    private final Map<String, Command> known = new HashMap<>();
    private final CommandMap commandMap = mock(CommandMap.class);
    private final CordsPlugin.AliasRegistry aliases = new CordsPlugin.AliasRegistry();

    @BeforeEach
    void setUp() {
        when(commandMap.getKnownCommands()).thenReturn(known);
        when(commandMap.register(eq(NAMESPACE), any(Command.class))).thenAnswer(invocation -> {
            Command command = invocation.getArgument(1);
            known.put(NAMESPACE + ":" + command.getName(), command);
            known.put(command.getName(), command);
            return true;
        });
    }

    @Test
    void skipsConflictsWithExistingCommandsAndAliases() {
        Command other = mock(Command.class);
        known.put("pc", other);
        known.put("pointcoordinates:pt", other);
        register("pc");
        register("pt");
        aliases.clear(commandMap);
        verify(commandMap, never()).register(eq(NAMESPACE), any(Command.class));
        verify(other, never()).unregister(commandMap);
        assertEquals(Map.of("pc", other, "pointcoordinates:pt", other), known);
    }

    @Test
    void reloadPreservesCommandsReplacedByAnotherPlugin() {
        Command pc = register("pc");
        Command pt = register("pt");
        Command other = mock(Command.class);
        known.put("pc", other);
        known.put("pointcoordinates:pt", other);
        aliases.clear(commandMap);
        aliases.clear(commandMap);
        assertEquals(Map.of("pc", other, "pointcoordinates:pt", other), known);
        verify(pc).unregister(commandMap);
        verify(pt).unregister(commandMap);
        verify(other, never()).unregister(commandMap);
    }

    @Test
    void aliasesCanBeDisabledAndEnabledAgain() {
        for (String name : new String[]{"cords", "pc", "pt"}) {
            Command original = register(name);
            assertSame(original, known.get(name));
            assertSame(original, known.get(NAMESPACE + ":" + name));
            aliases.clear(commandMap);
            assertTrue(known.isEmpty());
            assertSame(register(name), known.get(name));
            aliases.clear(commandMap);
        }
    }

    private Command register(String name) {
        Command command = mock(Command.class);
        when(command.getName()).thenReturn(name);
        aliases.register(commandMap, NAMESPACE, command);
        return command;
    }
}
