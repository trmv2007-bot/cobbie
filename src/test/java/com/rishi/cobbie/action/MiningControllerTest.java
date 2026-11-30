package com.rishi.cobbie.action;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiningControllerTest {

    @Test
    void blockSurvivesUntilAccumulatedProgressReachesOne() {
        MiningController controller = new MiningController();
        controller.begin(new BlockPos(1, 2, 3));

        MiningController.Tick first = controller.advance(0.20F);
        assertFalse(first.complete());
        assertEquals(0.20F, first.progress(), 0.0001F);
        assertEquals(2, first.crackStage());

        MiningController.Tick second = controller.advance(0.20F);
        assertFalse(second.complete());
        assertEquals(0.40F, second.progress(), 0.0001F);

        MiningController.Tick last = controller.advance(0.60F);
        assertTrue(last.complete());
        assertEquals(1.0F, last.progress(), 0.0001F);
        assertEquals(9, last.crackStage());
    }

    @Test
    void crackStageIsClampedLikeVanilla() {
        MiningController controller = new MiningController();
        controller.begin(new BlockPos(4, 5, 6));

        assertEquals(0, controller.advance(0.09F).crackStage());
        assertEquals(1, controller.advance(0.01F).crackStage());
        for (int i = 0; i < 20 && controller.snapshot().status() == MiningController.Status.MINING; i++) {
            controller.advance(0.10F);
        }

        assertEquals(1.0F, controller.snapshot().progress(), 0.0001F);
        assertEquals(9, controller.snapshot().crackStage());
        assertEquals(MiningController.Status.COMPLETE, controller.snapshot().status());
    }

    @Test
    void beginningAnotherTargetStartsFromZero() {
        MiningController controller = new MiningController();
        controller.begin(new BlockPos(1, 2, 3));
        controller.advance(0.90F);

        controller.begin(new BlockPos(7, 8, 9));

        assertEquals(new BlockPos(7, 8, 9), controller.snapshot().target());
        assertEquals(0.0F, controller.snapshot().progress(), 0.0001F);
        assertEquals(0, controller.snapshot().crackStage());
        assertEquals(MiningController.Status.MINING, controller.snapshot().status());
    }

    @Test
    void cancellationClearsTargetProgressAndStage() {
        MiningController controller = new MiningController();
        controller.begin(new BlockPos(1, 2, 3));
        controller.advance(0.50F);

        controller.cancel();

        assertNull(controller.snapshot().target());
        assertEquals(0.0F, controller.snapshot().progress(), 0.0001F);
        assertEquals(0, controller.snapshot().crackStage());
        assertEquals(MiningController.Status.CANCELLED, controller.snapshot().status());
    }
}
