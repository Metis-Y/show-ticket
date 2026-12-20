package com.showticket.ticket;

import com.showticket.dto.Result;
import com.showticket.entity.RefundMaterial;
import com.showticket.mapper.RefundWorkflowMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class RefundImageService {

    private final RefundWorkflowMapper drafts;
    private final RefundDraftService draftService;
    private final Path directory = Files.isRegularFile(Path.of("backend/pom.xml"))
            ? Path.of("backend/data/refund-materials") : Path.of("data/refund-materials");

    public Result upload(Long userId, Long draftId, List<MultipartFile> images) {
        if (drafts.findTicketId(draftId, userId) == null) {
            return Result.fail("申请草稿不存在");
        }
        if (images == null || images.isEmpty()) {
            return Result.fail("请选择图片或直接跳过上传");
        }

        List<RefundMaterial> saved = new ArrayList<>();
        boolean attached = false;
        try {
            Files.createDirectories(directory);
            for (MultipartFile image : images) {
                if (image.isEmpty() || image.getSize() > 1024 * 1024) {
                    return Result.fail("请选择不超过 1 MB 的非空图片");
                }
                String suffix = imageSuffix(image);
                if (suffix == null) {
                    return Result.fail("仅支持 JPG 或 PNG 图片");
                }
                String name = UUID.randomUUID() + suffix;
                RefundMaterial material = new RefundMaterial();
                material.setFilePath(name);
                material.setFileSize(image.getSize());
                saved.add(material);
                try (InputStream input = image.getInputStream()) {
                    Files.copy(input, directory.resolve(name));
                }
            }
            Result result = draftService.attach(userId, draftId, saved);
            attached = result.getSuccess();
            return result;
        } catch (IOException e) {
            return Result.fail("图片保存失败，请重新上传或跳过");
        } finally {
            if (!attached) {
                removeFiles(saved);
            }
        }
    }

    private String imageSuffix(MultipartFile image) throws IOException {
        try (InputStream input = image.getInputStream();
             ImageInputStream stream = ImageIO.createImageInputStream(input)) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream);
                String format = reader.getFormatName();
                if (reader.getWidth(0) < 1 || reader.getHeight(0) < 1) {
                    return null;
                }
                if ("JPEG".equalsIgnoreCase(format)) {
                    return ".jpg";
                }
                return "PNG".equalsIgnoreCase(format) ? ".png" : null;
            } finally {
                reader.dispose();
            }
        }
    }

    private void removeFiles(List<RefundMaterial> saved) {
        for (RefundMaterial material : saved) {
            try {
                Files.deleteIfExists(directory.resolve(material.getFilePath()));
            } catch (IOException e) {
                log.warn("未绑定的退款材料清理失败");
            }
        }
    }
}
