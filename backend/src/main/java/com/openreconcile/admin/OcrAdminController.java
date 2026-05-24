package com.openreconcile.admin;

import com.openreconcile.ingest.ocr.OcrRouteStatus;
import com.openreconcile.ingest.ocr.OcrRouter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin view of the OCR routes: what is selected and whether each route is ready. */
@RestController
@RequestMapping("/api/admin/ocr")
public class OcrAdminController {
    private final OcrRouter router;

    public OcrAdminController(OcrRouter router) {
        this.router = router;
    }

    @GetMapping("/status")
    public OcrRouteStatus status() {
        return router.status();
    }
}
