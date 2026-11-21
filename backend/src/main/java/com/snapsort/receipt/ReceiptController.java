package com.snapsort.receipt;

import com.snapsort.receipt.ReceiptDtos.Accepted;
import com.snapsort.receipt.ReceiptDtos.EditItem;
import com.snapsort.receipt.ReceiptDtos.EditReceipt;
import com.snapsort.receipt.ReceiptDtos.ReceiptDetail;
import com.snapsort.receipt.ReceiptDtos.ReceiptView;
import com.snapsort.user.CurrentUser;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
public class ReceiptController {

    private final ReceiptService service;

    public ReceiptController(ReceiptService service) {
        this.service = service;
    }

    @PostMapping(value = "/receipts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted upload(@CurrentUser long userId,
                           @RequestParam("file") MultipartFile file) throws IOException {
        return new Accepted(service.upload(userId, file.getBytes()), ReceiptStatus.PROCESSING);
    }

    @GetMapping("/receipts")
    public List<ReceiptView> list(@CurrentUser long userId) {
        return service.list(userId);
    }

    @GetMapping("/receipts/{id}")
    public ReceiptDetail get(@CurrentUser long userId, @PathVariable long id) {
        return service.get(userId, id);
    }

    @GetMapping("/receipts/{id}/image")
    public ResponseEntity<byte[]> image(@CurrentUser long userId, @PathVariable long id) {
        var img = service.image(userId, id);
        return ResponseEntity.ok()
                .contentType(img.type().mediaType())
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .body(img.bytes());
    }

    @PatchMapping("/receipts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void edit(@CurrentUser long userId, @PathVariable long id,
                     @Valid @RequestBody EditReceipt body) {
        service.edit(userId, id, body);
    }

    @PostMapping("/receipts/{id}/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@CurrentUser long userId, @PathVariable long id) {
        service.confirm(userId, id);
    }

    @PostMapping("/receipts/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted retry(@CurrentUser long userId, @PathVariable long id) {
        service.retry(userId, id);
        return new Accepted(id, ReceiptStatus.PROCESSING);
    }

    @DeleteMapping("/receipts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@CurrentUser long userId, @PathVariable long id) {
        service.delete(userId, id);
    }

    @PatchMapping("/items/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void editItem(@CurrentUser long userId, @PathVariable long id,
                         @Valid @RequestBody EditItem body) {
        service.editItem(userId, id, body);
    }
}
