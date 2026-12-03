package com.loopback.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Shows INHERITANCE and POLYMORPHISM: one list of User, each subclass answers in its own way. */
class UserHierarchyTest {

    private static List<User> everyone() {
        LocalDateTime t = LocalDateTime.now();
        return List.of(
                new Donor(1, "d@x.com", "Dee", null, AccountStatus.ACTIVE, false, t),
                new RecipientOrganization(2, "n@x.com", "Nan", null, AccountStatus.ACTIVE, false, t, 1, "Helpers",
                        null, "addr", 1, "Nan", null, List.of(1, 2)),
                new Volunteer(3, "v@x.com", "Vee", null, AccountStatus.ACTIVE, false, t, 1, 1, VehicleType.BIKE, 20),
                new Admin(4, "a@x.com", "Ann", null, AccountStatus.ACTIVE, false, t));
    }

    @Test
    void everySubclassHasItsOwnDashboardAndRole() {
        List<Role> roles = everyone().stream().map(User::getRole).toList();
        assertEquals(List.of(Role.DONOR, Role.NGO, Role.VOLUNTEER, Role.ADMIN), roles);
        for (User u : everyone()) {
            assertFalse(u.getDashboardActions().isEmpty(), u.getRole() + " needs dashboard actions");
        }
    }

    @Test
    void dashboardsDiffer() {
        List<User> all = everyone();
        assertFalse(all.get(0).getDashboardActions().equals(all.get(3).getDashboardActions()));
    }

    @Test
    void profileDetailsNeverContainPasswords() {
        for (User u : everyone()) {
            assertFalse(u.getProfileDetails().keySet().stream().anyMatch(k -> k.toLowerCase().contains("password")));
        }
    }

    @Test
    void ngoAndVolunteerSpecificBehaviour() {
        RecipientOrganization ngo = (RecipientOrganization) everyone().get(1);
        assertTrue(ngo.servesArea(2));
        assertFalse(ngo.servesArea(9));
        Volunteer v = (Volunteer) everyone().get(2);
        assertTrue(v.canCarry(20));
        assertFalse(v.canCarry(21));
    }

    @Test
    void statusChangeIsValidated() {
        User u = everyone().get(0);
        assertThrows(IllegalStateException.class, () -> u.changeStatus(AccountStatus.PENDING));
        u.changeStatus(AccountStatus.SUSPENDED);
        assertFalse(u.isActive());
    }
}
