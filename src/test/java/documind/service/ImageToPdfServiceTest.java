package documind.service;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImageToPdfServiceTest {

	private final ImageToPdfService service = new ImageToPdfService();

	private byte[] samplePng(Color color) throws IOException {
		BufferedImage img = new BufferedImage(120, 160, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		g.setColor(color);
		g.fillRect(0, 0, 120, 160);
		g.dispose();

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(img, "png", out);
		return out.toByteArray();
	}

	@Test
	void convertImagesToPdf_createsMultiPagePdf() throws IOException {
		MultipartFile img1 = new MockMultipartFile("images", "p1.png", "image/png", samplePng(Color.RED));
		MultipartFile img2 = new MockMultipartFile("images", "p2.png", "image/png", samplePng(Color.BLUE));

		byte[] pdfBytes = service.convertImagesToPdf(List.of(img1, img2));

		assertTrue(pdfBytes.length > 100);
		assertEquals(2, service.getPageCount(pdfBytes));
	}

	@Test
	void extractPageRange_slicesRequestedPages() throws IOException {
		MultipartFile img1 = new MockMultipartFile("images", "p1.png", "image/png", samplePng(Color.RED));
		MultipartFile img2 = new MockMultipartFile("images", "p2.png", "image/png", samplePng(Color.GREEN));
		MultipartFile img3 = new MockMultipartFile("images", "p3.png", "image/png", samplePng(Color.BLUE));

		byte[] fullPdf = service.convertImagesToPdf(List.of(img1, img2, img3));
		byte[] sliced = service.extractPageRange(fullPdf, "1,3");

		assertEquals(2, service.getPageCount(sliced));
	}

	@Test
	void extractPageRange_invalidRangeThrowsException() throws IOException {
		MultipartFile img1 = new MockMultipartFile("images", "p1.png", "image/png", samplePng(Color.RED));
		byte[] fullPdf = service.convertImagesToPdf(List.of(img1));

		assertThrows(IllegalArgumentException.class, () -> service.extractPageRange(fullPdf, "1-5"));
	}

}