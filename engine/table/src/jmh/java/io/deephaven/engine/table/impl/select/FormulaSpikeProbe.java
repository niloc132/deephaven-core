//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.select;

import io.deephaven.engine.table.Table;
import io.deephaven.engine.testutil.junit4.EngineCleanup;
import io.deephaven.engine.util.TableTools;

/** DH-24517 spike probe: prints the javac kernel source the engine generates for each spike formula. */
public class FormulaSpikeProbe {
    public static void main(String[] args) throws Exception {
        System.setProperty("Configuration.rootFile", "dh-tests.prop");
        System.setProperty("workspace", "build/workspace");
        final EngineCleanup engine = new EngineCleanup();
        engine.setUp();
        try {
            final Table t = TableTools.emptyTable(10).update("A=(int)i", "B=(int)i*2", "X=i*0.5", "Y=i*1.5",
                    "D=i*1.0", "S=`s`+i");
            for (final String f : args) {
                final FormulaColumn fc = FormulaColumn.createFormulaColumn("R", f);
                fc.initInputs(t.getRowSet(), t.getColumnSourceMap());
                fc.initDef(t.getDefinition().getColumnNameMap());
                System.out.println("==== " + f);
                System.out.println(((DhFormulaColumn) fc).generateKernelClassBody());
            }
        } finally {
            engine.tearDown();
        }
    }
}
