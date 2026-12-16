package net.tfminecraft.thievery.publictake;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import net.tfminecraft.thievery.owner.CharacterNames;
import net.tfminecraft.thievery.owner.OwnerIdentity;
import net.tfminecraft.thievery.testsupport.FactionFixture;
import net.tfminecraft.tlibs.character.CharacterStatus;
import net.tfminecraft.thievery.testsupport.Said;

class AllowanceCommandTest {
    FactionFixture identity;
    MockedStatic<CharacterNames> names;
    CommandSender staff;
    final UUID owner = UUID.randomUUID();
    PublicTakeLedger ledger;

    @BeforeEach
    void setUp() {
        identity = new FactionFixture();
        names = mockStatic(CharacterNames.class);
        staff = mock(CommandSender.class);
        ledger = new PublicTakeLedger();
        PublicTakes.install(new PublicTakes(null, ledger, System::currentTimeMillis, null));
    }

    @AfterEach
    void tearDown() {
        PublicTakes.install(new PublicTakes(null, new PublicTakeLedger(), System::currentTimeMillis, null));
        names.close();
        identity.close();
    }

    String name(UUID id) {
        return "Char-" + id.toString().substring(0, 4);
    }

    @Test
    void wrongArgumentsGetTheUsage() {
        for (String[] args : new String[][] { {}, { "a", "b", "c" }, { "a", "wipe" } }) {
            AllowanceCommand.handle(staff, args);
        }
        assertEquals(3, Said.all().stream().filter(line -> line.equals("Usage: /thievery allowance <character|uuid> [reset]")).count());
    }

    @Test
    void charactersAreFoundByUuidOrByASingleName() {
        AllowanceCommand.handle(staff, new String[] { "Kira" });
        assertTrue(Said.all().getLast().contains("No single character is called Kira"), "names unavailable");
        names.when(CharacterNames::available).thenReturn(true);
        names.when(() -> CharacterNames.find("Kira")).thenReturn(List.of(FactionFixture.info(owner, owner, CharacterStatus.ALIVE)));
        AllowanceCommand.handle(staff, new String[] { "Kira" });
        assertTrue(Said.all().getLast().contains("Nobody holds deposit credit with " + name(owner)));
        names.when(() -> CharacterNames.find("Twins")).thenReturn(List.of(
                FactionFixture.info(UUID.randomUUID(), owner, CharacterStatus.ALIVE),
                FactionFixture.info(UUID.randomUUID(), owner, CharacterStatus.ALIVE)));
        AllowanceCommand.handle(staff, new String[] { "Twins" });
        assertTrue(Said.all().getLast().contains("No single character is called Twins"));
        names.when(() -> CharacterNames.find("1-1-1-1-1")).thenReturn(List.of());
        AllowanceCommand.handle(staff, new String[] { "1-1-1-1-1" });
        assertTrue(Said.all().getLast().contains("No single character"), "a loose UUID is read as a name");
    }

    @Test
    void theReportShowsThePoolWhenItFillsBackAndEveryCredit() {
        AllowanceCommand.handle(staff, new String[] { owner.toString() });
        assertTrue(Said.all().get(0).contains(name(owner) + ": 0.0 of 90.0 taken by outsiders in the last 24 hours, 90.0 left."),
                Said.all().get(0));
        assertFalse(Said.all().get(0).contains("back in"));
        Said.clear();
        UUID thief = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(unknown)).thenReturn(Optional.empty());
        ledger.take(owner, thief, 30, System.currentTimeMillis());
        ledger.deposit(owner, thief, 12.25);
        ledger.deposit(owner, unknown, 1);
        AllowanceCommand.handle(staff, new String[] { owner.toString() });
        assertTrue(Said.all().get(0).contains("30.0 of 90.0") && Said.all().get(0).contains("60.0 left. All of it is back in 1 day(s), 0 hour(s)"),
                Said.all().get(0));
        assertTrue(Said.all().stream().anyMatch(line -> line.contains(name(thief) + " may take back 12.3")), Said.all().toString());
        assertTrue(Said.all().stream().anyMatch(line -> line.contains(unknown + " may take back 1.0")), Said.all().toString());
    }

    @Test
    void resetClearsThePoolButKeepsCredit() {
        UUID thief = UUID.randomUUID();
        ledger.take(owner, thief, 30, System.currentTimeMillis());
        ledger.deposit(owner, thief, 5);
        AllowanceCommand.handle(staff, new String[] { owner.toString(), "RESET" });
        assertEquals(0, ledger.used(owner, PublicTakes.windowMillis(), System.currentTimeMillis()));
        assertEquals(5, ledger.credit(owner, thief));
        assertTrue(Said.all().getLast().contains("Reset the public-take allowance of") && Said.all().getLast().contains(name(owner)));
        identity.identity().when(() -> OwnerIdentity.info(owner)).thenReturn(Optional.empty());
        AllowanceCommand.handle(staff, new String[] { owner.toString(), "reset" });
        assertTrue(Said.all().getLast().contains(owner.toString()), "an unknown character shows its UUID");
    }
}
