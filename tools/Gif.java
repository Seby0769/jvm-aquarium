import javax.imageio.*; import javax.imageio.metadata.*; import javax.imageio.stream.*;
import java.awt.image.BufferedImage; import java.io.File; import java.util.*;
/** Joins PNG frames into a GIF: java tools/Gif.java framesDir out.gif first last step delayHundredths */
class Gif { public static void main(String[] a) throws Exception {
  File[] f = new File(a[0]).listFiles((d, n) -> n.endsWith(".png")); Arrays.sort(f);
  int from = Integer.parseInt(a[2]), to = Math.min(f.length, Integer.parseInt(a[3])), step = Integer.parseInt(a[4]);
  ImageWriter w = ImageIO.getImageWritersByFormatName("gif").next(); new File(a[1]).delete();
  try (ImageOutputStream o = ImageIO.createImageOutputStream(new File(a[1]))) { w.setOutput(o); w.prepareWriteSequence(null);
    for (int i = from; i < to; i += step) { BufferedImage im = ImageIO.read(f[i]);
      IIOMetadata m = w.getDefaultImageMetadata(new ImageTypeSpecifier(im), null); String fmt = m.getNativeMetadataFormatName();
      IIOMetadataNode r = (IIOMetadataNode) m.getAsTree(fmt), g = null; for (int k = 0; k < r.getLength(); k++) if (r.item(k).getNodeName().equals("GraphicControlExtension")) g = (IIOMetadataNode) r.item(k);
      g.setAttribute("delayTime", a[5]); g.setAttribute("disposalMethod", "none");
      if (i == from) { IIOMetadataNode x = new IIOMetadataNode("ApplicationExtensions"), n = new IIOMetadataNode("ApplicationExtension"); n.setAttribute("applicationID", "NETSCAPE"); n.setAttribute("authenticationCode", "2.0"); n.setUserObject(new byte[]{1, 0, 0}); x.appendChild(n); r.appendChild(x); }
      m.setFromTree(fmt, r); w.writeToSequence(new IIOImage(im, null, m), null); }
    w.endWriteSequence(); } } }
