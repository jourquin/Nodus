/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 *
 * <p>Center for Operations Research and Econometrics (CORE)
 *
 * <p>http://www.uclouvain.be
 *
 * <p>This file is part of Nodus.
 *
 * <p>Nodus is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * <p>This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * <p>You should have received a copy of the GNU General Public License along with this program. If
 * not, see http://www.gnu.org/licenses/.
 */

package com.bbn.openmap.gui.menu;

import com.bbn.openmap.MapBean;
import com.bbn.openmap.image.AbstractImageFormatter;
import com.bbn.openmap.image.ImageFormatter;
import edu.uclouvain.core.nodus.compute.results.ResultMapDecoration;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;

/**
 * Exports the map without the component border and includes result annotations at any image size.
 *
 * @author Bart Jourquin
 */
public class NodusSaveAsImageMenuItem extends SaveAsImageMenuItem {

  private static final long serialVersionUID = -3297065152534869002L;

  /**
   * Calls the constructor of the super class. Needed because no default constructor exists in super
   * class.
   *
   * @param display A String that will be displayed when this menuitem is shown in GUI
   * @param inFormatter A formatter that knows how to generate an image from MapBean.
   */
  public NodusSaveAsImageMenuItem(String display, AbstractImageFormatter inFormatter) {
    super(display, inFormatter);
  }

  /** Removes the border before calling the original method, then restores the border. */
  @Override
  public void actionPerformed(ActionEvent ae) {

    // Save the current border and remove it
    MapBean mb = (MapBean) mapHandler.get("com.bbn.openmap.MapBean");
    if (mb != null) {
      // Remove the border
      Border oldBorder = mb.getBorder();
      mb.setBorder(new EmptyBorder(0, 0, 0, 0));

      AbstractImageFormatter formatter = getFormatter();
      try {
        if (formatter != null && ResultMapDecoration.isPresent(mb)) {
          setFormatter(new DecoratedFormatter(mb, formatter));
        }
        super.actionPerformed(ae);
      } finally {
        setFormatter(formatter);
        mb.setBorder(oldBorder);
      }
    }
  }

  /** Adds annotations before encoding resized renders, which OpenMap paints layer by layer. */
  static final class DecoratedFormatter extends AbstractImageFormatter {
    private final MapBean map;
    private final AbstractImageFormatter delegate;

    DecoratedFormatter(MapBean map, AbstractImageFormatter delegate) {
      this.map = map;
      this.delegate = delegate;
    }

    @Override
    public byte[] getImageFromMapBean(MapBean bean, int width, int height, boolean scaleImage) {
      if (width == bean.getProjection().getWidth() && height == bean.getProjection().getHeight()) {
        return delegate.getImageFromMapBean(bean, width, height, scaleImage);
      }
      return super.getImageFromMapBean(bean, width, height, scaleImage);
    }

    @Override
    public Graphics getGraphics(int width, int height) {
      Graphics graphics = delegate.getGraphics(width, height);
      setBufferedImage(delegate.getBufferedImage());
      return graphics;
    }

    @Override
    public byte[] formatImage(BufferedImage image) {
      Graphics2D graphics = image.createGraphics();
      try {
        ResultMapDecoration.paint(map, graphics, image.getWidth(), image.getHeight());
      } finally {
        graphics.dispose();
      }
      return delegate.formatImage(image);
    }

    @Override
    public ImageFormatter makeClone() {
      return delegate.makeClone();
    }

    @Override
    public String getFormatLabel() {
      return delegate.getFormatLabel();
    }

    @Override
    public String getContentType() {
      return delegate.getContentType();
    }

    @Override
    protected boolean imageFormatSupportTransparentPixel() {
      return false;
    }

    @Override
    protected boolean imageFormatSupportAlphaChannel() {
      return false;
    }
  }
}
