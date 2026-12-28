package com.quang.identity_service.configuration;

import org.apache.fesod.sheet.write.handler.SheetWriteHandler;
import org.apache.fesod.sheet.write.metadata.holder.WriteSheetHolder;
import org.apache.fesod.sheet.write.metadata.holder.WriteWorkbookHolder;

public class FreezeHeaderHandler implements SheetWriteHandler {
    @Override
    public void afterSheetCreate(WriteWorkbookHolder workbookHolder, WriteSheetHolder sheetHolder) {
        sheetHolder.getSheet().createFreezePane(0, 1);
    }
}
