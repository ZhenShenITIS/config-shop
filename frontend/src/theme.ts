import { Button, Modal, SegmentedControl, createTheme } from '@mantine/core';

export const theme = createTheme({
  colors: {
    sky: [
      '#f2faff', '#e4f4fd', '#c4e8f8', '#9cd9f5', '#71c9ef',
      '#47b4e7', '#249edc', '#1688c3', '#0b74aa', '#11567f',
    ],
  },
  primaryColor: 'sky',
  primaryShade: 8,
  black: '#101314',
  fontFamily: 'var(--crump-body)',
  headings: { fontFamily: 'var(--crump-display)', fontWeight: '800' },
  defaultRadius: 'md',
  components: {
    Button: Button.extend({
      defaultProps: { radius: 'xl' },
      classNames: { root: 'crump-button' },
    }),
    Modal: Modal.extend({
      defaultProps: { radius: 'lg', padding: 'xl' },
      classNames: { title: 'dialog-title' },
    }),
    SegmentedControl: SegmentedControl.extend({
      defaultProps: { color: 'sky.8', radius: 'xl', withItemsBorders: false },
      classNames: { root: 'subscription-tabs' },
    }),
  },
});
