package com.ecut.agentops.service;

import com.ecut.agentops.model.DiagnosisTaskStatus;
import com.ecut.agentops.model.IncidentStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IncidentStateMachineTest {

    @Test
    void legalTransitionsAreAllowed() {
        assertTrue(IncidentStateMachine.canTransit(IncidentStatus.NEW, IncidentStatus.TRIAGED));
        assertTrue(IncidentStateMachine.canTransit(IncidentStatus.NEW, IncidentStatus.INVESTIGATING));
        assertTrue(IncidentStateMachine.canTransit(IncidentStatus.TRIAGED, IncidentStatus.INVESTIGATING));
        assertTrue(IncidentStateMachine.canTransit(IncidentStatus.INVESTIGATING, IncidentStatus.COMPLETED));
        assertTrue(IncidentStateMachine.canTransit(IncidentStatus.INVESTIGATING, IncidentStatus.FAILED));
    }

    @Test
    void newCannotJumpDirectlyToCompleted() {
        assertFalse(IncidentStateMachine.canTransit(IncidentStatus.NEW, IncidentStatus.COMPLETED));
    }

    @Test
    void terminalStatesHaveNoOutgoingTransitions() {
        assertFalse(IncidentStateMachine.canTransit(IncidentStatus.COMPLETED, IncidentStatus.INVESTIGATING));
        assertFalse(IncidentStateMachine.canTransit(IncidentStatus.FAILED, IncidentStatus.INVESTIGATING));
        assertTrue(IncidentStateMachine.allowedTargets(IncidentStatus.COMPLETED).isEmpty());
        assertTrue(IncidentStateMachine.allowedTargets(IncidentStatus.FAILED).isEmpty());
    }

    @Test
    void backwardsTransitionsAreRejected() {
        assertFalse(IncidentStateMachine.canTransit(IncidentStatus.INVESTIGATING, IncidentStatus.TRIAGED));
        assertFalse(IncidentStateMachine.canTransit(IncidentStatus.COMPLETED, IncidentStatus.NEW));
    }

    @Test
    void taskTransitionsFollowPendingRunningTerminal() {
        assertTrue(IncidentStateMachine.canTransit(DiagnosisTaskStatus.PENDING, DiagnosisTaskStatus.RUNNING));
        assertTrue(IncidentStateMachine.canTransit(DiagnosisTaskStatus.RUNNING, DiagnosisTaskStatus.COMPLETED));
        assertTrue(IncidentStateMachine.canTransit(DiagnosisTaskStatus.RUNNING, DiagnosisTaskStatus.FAILED));
        assertFalse(IncidentStateMachine.canTransit(DiagnosisTaskStatus.PENDING, DiagnosisTaskStatus.COMPLETED));
        assertFalse(IncidentStateMachine.canTransit(DiagnosisTaskStatus.COMPLETED, DiagnosisTaskStatus.RUNNING));
    }
}
